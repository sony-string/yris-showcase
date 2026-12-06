package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.testsupport.TestTokens;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 실시간 연결 통합 테스트 공통 — {@code stub} 프로파일(고정 방 R1·R2·R3) + Testcontainers, 실제 WebSocket으로 원문 STOMP를
 * 주고받는다.
 *
 * <p>감사 주기는 길게 두어 테스트 도중 끼어들지 않게 하고(감사를 보는 테스트는 직접 부른다), CONNECT 대기는 1초·검사 0.5초로 줄인다. 테스트마다 고정 방을
 * 처음 상태로 되돌리고 Redis를 비우며 관측 자리를 되돌린다.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "yris.realtime.audit.period=1h",
      "yris.realtime.connect-timeout=1s",
      "yris.realtime.connect-timeout-check=500ms"
    })
@ActiveProfiles("stub")
@Import({TestcontainersConfiguration.class, RealtimeProbes.class})
abstract class RealtimeTestSupport {

  static final JsonMapper JSON = JsonMapper.builder().build();

  /** 「오지 않음」을 확인할 때 기다리는 시간. */
  static final Duration QUIET = Duration.ofMillis(600);

  @LocalServerPort int port;
  @Autowired StringRedisTemplate redis;
  @Autowired MeterRegistry meters;
  @Autowired LocalSessionRegistry registry;
  @Autowired SocketTable sockets;
  @Autowired SimpleBrokerSubscriptions broker;
  @Autowired RealtimeProbes.ProbeController probe;
  @Autowired RealtimeProbes.RecordingLifecycle lifecycle;
  @Autowired RealtimeProbes.CountingBinding binding;
  @Autowired RealtimeProbes.FaultyRoomAccess rooms;
  @Autowired RealtimeProbes.FaultyRoomAudit audit;
  @Autowired RealtimeProbes.SwitchableControlPublisher control;
  @Autowired RealtimeProbes.AfterAccessHook afterAccess;
  @Autowired RealtimeProbes.BrokerStageHook brokerStage;
  @Autowired RealtimeProbes.DelayedBrokerSubscriptions delayedBroker;
  @Autowired RealtimeProbes.SwitchableChatDelivery chatDelivery;
  @Autowired RoomEventBus roomEvents;
  @Autowired SimpMessagingTemplate messaging;

  @Autowired
  @Qualifier("clientInboundChannel")
  ExecutorSubscribableChannel inbound;

  @Autowired
  @Qualifier("clientOutboundChannel")
  ExecutorSubscribableChannel outboundChannel;

  final List<StompTestClient> clients = new ArrayList<>();
  final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void resetState() throws Exception {
    assertThat(post("/stub/reset", "", null).statusCode()).isEqualTo(200);
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
    probe.arrivals.clear();
    probe.typed.clear();
    lifecycle.reset();
    binding.reset();
    rooms.reset();
    audit.reset();
    control.reset();
    afterAccess.reset();
    brokerStage.reset();
    delayedBroker.reset();
    chatDelivery.reset();
  }

  @AfterEach
  void closeClients() {
    try {
      clients.forEach(StompTestClient::close);
      clients.clear();
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> sockets.openCount() == 0);
    } finally {
      outboundHook().reset();
      inboundHook().reset();
    }
  }

  /** WebSocket만 연다(CONNECT 전). */
  StompTestClient open() throws Exception {
    StompTestClient client = StompTestClient.open(port);
    clients.add(client);
    return client;
  }

  /** 사용자로 접속하고 CONNECTED를 확인한다. */
  StompTestClient connected(UUID userId) throws Exception {
    StompTestClient client = open();
    assertThat(client.connect(TestTokens.access(userId)).command()).isEqualTo("CONNECTED");
    return client;
  }

  /** 사용자로 접속하고 개인 큐 둘을 구독한다. */
  StompTestClient ready(UUID userId) throws Exception {
    StompTestClient client = connected(userId);
    client.subscribeConfirmed("errors", Destinations.USER_ERRORS);
    client.subscribeConfirmed("notices", Destinations.USER_ROOM);
    return client;
  }

  /** 새 공개방을 만들고(방장은 새 사용자) U1·U2를 참여시킨다. */
  String createRoomWithU1U2() throws Exception {
    UUID host = UUID.randomUUID();
    HttpResponse<String> created =
        post(
            "/v1/rooms",
            """
            {"title": "실시간", "visibility": "PUBLIC", "cowatchTitleId": 17,
             "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
            """,
            host);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
    String roomId = JSON.readTree(created.body()).get("roomId").asString();
    for (UUID member :
        List.of(
            com.yris.cowatch.common.stub.StubFixtures.U1,
            com.yris.cowatch.common.stub.StubFixtures.U2)) {
      assertThat(post("/v1/rooms/" + roomId + "/join", "", member).statusCode()).isEqualTo(200);
    }
    return roomId;
  }

  HttpResponse<String> post(String path, String json, UUID userId) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json));
    if (userId != null) {
      request.header("Authorization", "Bearer " + TestTokens.access(userId));
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  static String topic(String roomId, String domain) {
    return "/topic/rooms/" + roomId + "/" + domain;
  }

  static String app(String roomId, String domain) {
    return "/app/rooms/" + roomId + "/" + domain;
  }

  static JsonNode json(String body) {
    return JSON.readTree(body);
  }

  /** 단순 브로커가 그 목적지 방송을 보낼 곳(세션 → 구독 id). */
  MultiValueMap<String, String> brokerSubscribers(String destination) {
    SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
    headers.setDestination(destination);
    return broker
        .handler()
        .getSubscriptionRegistry()
        .findSubscriptions(MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders()));
  }

  /** 그 사용자의 이 서버 연결 id — 연결이 하나일 때. */
  String connectionIdOf(UUID userId) {
    return registry.connectionsOf(userId).getFirst().connectionId();
  }

  /**
   * 채널의 시험 자리 — 문맥마다 채널에 한 번 붙이고 떼지 않는다. 테스트는 동작만 바꾸고, 끝나면 되돌린다(테스트가 끝날 때 공통으로도 되돌린다). 인터셉터를 떼는 순간
   * 다른 스레드가 그 채널로 보내던 중이면 스프링 인터셉터 사슬이 줄어든 목록을 옛 번호로 읽어 IndexOutOfBoundsException을 낸다. 붙이기는 기존 번호를
   * 밀지 않아 보내는 중이어도 안전하다.
   */
  static final class ChannelHook implements ExecutorChannelInterceptor {

    /** 보내기 전 — null을 돌려주면 버린다. */
    volatile UnaryOperator<Message<?>> onSend = UnaryOperator.identity();

    /** 실행 스레드에서 핸들러가 처리하기 직전. */
    volatile BiConsumer<Message<?>, MessageHandler> onHandle = (message, handler) -> {};

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
      return onSend.apply(message);
    }

    @Override
    public Message<?> beforeHandle(
        Message<?> message, MessageChannel channel, MessageHandler handler) {
      onHandle.accept(message, handler);
      return message;
    }

    void reset() {
      onSend = UnaryOperator.identity();
      onHandle = (message, handler) -> {};
    }
  }

  /** 송신 채널의 시험 자리. */
  ChannelHook outboundHook() {
    return hookOf(outboundChannel);
  }

  /** 인바운드 채널의 시험 자리. */
  ChannelHook inboundHook() {
    return hookOf(inbound);
  }

  private static ChannelHook hookOf(ExecutorSubscribableChannel channel) {
    synchronized (channel) {
      for (ChannelInterceptor interceptor : channel.getInterceptors()) {
        if (interceptor instanceof ChannelHook hook) {
          return hook;
        }
      }
      ChannelHook hook = new ChannelHook();
      channel.addInterceptor(hook);
      return hook;
    }
  }

  /**
   * 인바운드 채널에서 핸들러(단순 브로커·사용자 목적지·{@code @MessageMapping})에 닿은 프레임을 적는다. 닫으면 적기를 멈춘다.
   *
   * @return 적은 것 — 「핸들러 이름 명령 목적지」 한 줄씩
   */
  HandlerLog recordHandling() {
    HandlerLog log = new HandlerLog();
    inboundHook().onHandle = log::record;
    return log;
  }

  /** 핸들러에 닿은 프레임 기록. */
  final class HandlerLog implements AutoCloseable {

    final List<String> handled = new CopyOnWriteArrayList<>();

    private void record(Message<?> message, MessageHandler handler) {
      StompHeaderAccessor frame = StompHeaderAccessor.wrap(message);
      handled.add(
          handler.getClass().getSimpleName()
              + " "
              + frame.getMessageType()
              + " "
              + frame.getDestination());
    }

    /** 그 목적지로 핸들러에 닿은 수. */
    long reached(String destination) {
      return handled.stream().filter(line -> line.endsWith(" " + destination)).count();
    }

    @Override
    public void close() {
      inboundHook().reset();
    }
  }

  double counter(String name, String... tags) {
    Counter counter = meters.find(name).tags(tags).counter();
    return counter == null ? 0 : counter.count();
  }
}
