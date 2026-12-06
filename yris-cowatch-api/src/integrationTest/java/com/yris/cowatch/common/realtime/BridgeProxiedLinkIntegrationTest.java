package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.channelsByConnection;
import static com.yris.cowatch.common.realtime.BridgeTestKit.channelsByConnectionName;
import static com.yris.cowatch.common.realtime.BridgeTestKit.connect;
import static com.yris.cowatch.common.realtime.BridgeTestKit.counter;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoomAs;
import static com.yris.cowatch.common.realtime.BridgeTestKit.gauge;
import static com.yris.cowatch.common.realtime.BridgeTestKit.post;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomKeys;
import static com.yris.cowatch.common.realtime.BridgeTestKit.subscribeRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.timerCount;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topic;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topology;
import static com.yris.cowatch.common.realtime.StompTestClient.roomNotice;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.yris.cowatch.RabbitProxies;
import com.yris.cowatch.RabbitProxies.Link;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.chat.service.FloodConfigRefresher;
import com.yris.cowatch.common.config.ChatDynamoDbConfig;
import com.yris.cowatch.common.config.ChatLocalTableInitializer;
import com.yris.cowatch.common.event.ControlPublishException;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.rabbit.BridgeConnectionState;
import com.yris.cowatch.common.event.rabbit.RabbitRoomBinding;
import com.yris.cowatch.common.realtime.BridgeProbes.CountingAudit;
import com.yris.cowatch.common.realtime.BridgeProbes.HookedBindingChannel;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;

/**
 * 한 서버의 브로커 연결 하나만 느리거나 끊겼을 때 — S2는 프록시를 거쳐 브로커에 붙고(소비·발행 연결이 서로 다른 프록시), S1은 곧바로 붙는다.
 *
 * <p>브로커를 멈추는 장애와 달리 S2의 한 연결에만 걸려, 다른 서버와 S2의 다른 연결은 정상이다.
 */
class BridgeProxiedLinkIntegrationTest {

  private static ConfigurableApplicationContext s1;
  private static ConfigurableApplicationContext s2;

  private final List<StompTestClient> clients = new ArrayList<>();
  private final List<String> bound = new ArrayList<>();

  @BeforeAll
  static void startServers() {
    s1 = BridgeServers.start();
    s2 = BridgeServers.startThroughProxies();
    awaitConnected(s1);
    awaitConnected(s2);
  }

  @AfterAll
  static void stopServers() {
    s2.close();
    s1.close();
    // 닫은 문맥을 정적 필드에 남기면 테스트 JVM이 끝날 때까지 힙에서 빠지지 않는다.
    s2 = null;
    s1 = null;
  }

  @AfterEach
  void reset() {
    RabbitProxies.restore(Link.CONSUME);
    RabbitProxies.restore(Link.PUBLISH);
    clients.forEach(StompTestClient::close);
    clients.clear();
    Awaitility.await()
        .atMost(Duration.ofSeconds(40))
        .until(
            () ->
                state().consumeConnected()
                    && state().publish() == BridgeConnectionState.Publish.CONNECTED);
    bound.forEach(binding()::release);
    bound.clear();
    s2.getBean(HookedBindingChannel.class).reset();
    floodLimit(0, 0); // [비공개] 운영 값은 공개 저장소에서 제외
  }

  /** 채팅 도배 한도를 바꾼다 — 설정 행을 고치고 두 서버가 함께 읽는 Redis 설정 키로 바로 복사한다. */
  private static void floodLimit(int windowMs, int maxCount) {
    s2.getBean(JdbcTemplate.class)
        .update(
            """
            INSERT INTO chat_flood_config (id, window_ms, max_count) VALUES (1, ?, ?)
            ON CONFLICT (id) DO UPDATE SET window_ms = EXCLUDED.window_ms, max_count = EXCLUDED.max_count
            """,
            windowMs,
            maxCount);
    s2.getBean(FloodConfigRefresher.class).refresh();
  }

  private static BridgeConnectionState state() {
    return s2.getBean(BridgeConnectionState.class);
  }

  private static RabbitRoomBinding binding() {
    return s2.getBean(RabbitRoomBinding.class);
  }

  @Test
  @DisplayName(
      "소비 연결의 응답이 1.5초 늦으면 묶기는 묶기 마감(1초) 뒤 지연이 걷히기 전에 예외 없이 미확인으로 돌아오고 참조는 남으며 WARN bridge.bind.failed를 남긴다 "
          + "— 지연이 이어지는 동안 재시도가 실패해도 채널이 쌓이지 않고, 지연이 걷히면 다음 재시도에 묶여 rebind{retry} +1, 감사가 한 번 돈다")
  void slowBindReturnsUnconfirmedAndRetryBinds() throws Exception {
    String room = createRoom(s1);
    CountingAudit audit = s2.getBean(CountingAudit.class);
    double retriesBefore = counter(s2, "yris.bridge.rebind", "trigger", "retry");

    try (CapturedLogs logs = CapturedLogs.of(RabbitRoomBinding.class)) {
      RabbitProxies.delayResponses(Link.CONSUME, 1500);
      long started = System.nanoTime();
      BindStatus status = binding().acquire(room);
      long took = (System.nanoTime() - started) / 1_000_000;
      bound.add(room);
      int auditsBefore = audit.runNowCalls.get();

      assertThat(status).isEqualTo(BindStatus.UNCONFIRMED);
      // 묶기 마감 1초 + 느린 러너의 처리 여유 — 지연(1.5초)보다는 짧다.
      assertThat(took).isLessThanOrEqualTo(1300);
      assertThat(binding().references(room)).isEqualTo(1);
      assertThat(logs.events())
          .anySatisfy(
              event -> {
                assertThat(event.message()).isEqualTo("bridge.bind.failed");
                assertThat(event.keyValues()).containsEntry("roomId", room);
              });

      // 지연이 이어지는 동안 재시도가 몇 회차 실패한다 — 그때마다 버린 채널이 브로커에 남으면 안 된다.
      Thread.sleep(3500);
      assertThat(binding().confirmed(room)).isFalse();
      RabbitProxies.restore(Link.CONSUME);

      // 지연을 걷는 순간 재시도 하나가 상한(900ms)까지 매달려 있을 수 있다 — 재시도 주기(1초) 두 번을 넘겨 기다린다.
      Awaitility.await().atMost(Duration.ofSeconds(4)).until(() -> binding().confirmed(room));
      Thread.sleep(1500);
      assertThat(channelsByConnection().get("cowatch-api-" + topology(s2).instanceId()))
          .isLessThanOrEqualTo(8);
      assertThat(roomKeys(s2, room))
          .containsExactly("control:control.room." + room, "realtime:room." + room);
      assertThat(counter(s2, "yris.bridge.rebind", "trigger", "retry") - retriesBefore)
          .isEqualTo(1);
      assertThat(audit.runNowCalls.get() - auditsBefore).isEqualTo(1);
    }
  }

  @Test
  @DisplayName(
      "소비 연결의 응답이 1.5초 늦은 상태가 22초 이어지는 동안 소비자가 다시 시작하고(큐 삭제) 연결도 끊겼다 다시 붙어도, 이 서버의 브로커 채널은 연결당 8·서버당 16을 넘지 않는다")
  void channelCapHoldsWhileBrokerIsSlowAndConsumersRestart() throws Exception {
    List<String> rooms = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      rooms.add(createRoom(s1));
    }
    for (String room : rooms.subList(0, 3)) {
      assertThat(binding().acquire(room)).isEqualTo(BindStatus.CONFIRMED);
      bound.add(room);
    }
    String consume = "cowatch-api-" + topology(s2).instanceId();
    String publish = consume + ".publisher";
    List<Map<String, Integer>> samples = new ArrayList<>();

    CapturedLogs springLogs = CapturedLogs.of(CachingConnectionFactory.class);
    RabbitProxies.delayResponses(Link.CONSUME, 1500);
    long started = System.nanoTime();
    // 지연 중에 새 방을 묶어 재시도가 회차마다 돌게 한다.
    for (String room : rooms.subList(3, 6)) {
      assertThat(binding().acquire(room)).isEqualTo(BindStatus.UNCONFIRMED);
      bound.add(room);
    }
    // 연결은 둔 채 소비자를 다시 시작시키고(실시간 큐 삭제), 뒤에 연결도 끊었다 다시 붙인다.
    boolean queueDeleted = false;
    boolean dropped = false;
    while (System.nanoTime() - started < 22_000_000_000L) {
      long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
      if (!queueDeleted && elapsedMillis > 1000) {
        TestcontainersConfiguration.rabbitCtl("delete_queue", topology(s2).realtimeQueue());
        queueDeleted = true;
      }
      if (!dropped && elapsedMillis > 13_000) {
        RabbitProxies.dropConnections(Link.CONSUME);
        dropped = true;
      }
      samples.add(channelsByConnectionName());
    }
    RabbitProxies.restore(Link.CONSUME);
    Awaitility.await()
        .atMost(Duration.ofSeconds(60))
        .until(() -> rooms.stream().allMatch(binding()::confirmed));
    Thread.sleep(1500);
    samples.add(channelsByConnectionName());
    springLogs.close();

    assertThat(queueDeleted && dropped).isTrue();
    // 소비 연결 채널은 확인 모드로 열지 않는다 — 느린 브로커에서 확인 모드 켜기가 실패했다는 ERROR가 없다.
    assertThat(springLogs.errors())
        .noneMatch(message -> message.contains("receive publisher confirms"));
    assertThat(samples).hasSizeGreaterThanOrEqualTo(5);
    for (Map<String, Integer> sample : samples) {
      int consumeChannels = sample.getOrDefault(consume, 0);
      int publishChannels = sample.getOrDefault(publish, 0);
      assertThat(consumeChannels).as("소비 연결 채널 %s", samples).isLessThanOrEqualTo(8);
      assertThat(publishChannels).as("발행 연결 채널 %s", samples).isLessThanOrEqualTo(8);
      assertThat(consumeChannels + publishChannels).isLessThanOrEqualTo(16);
    }
    for (String room : rooms) {
      assertThat(roomKeys(s2, room))
          .containsExactly("control:control.room." + room, "realtime:room." + room);
    }
  }

  @Test
  @DisplayName(
      "브로커가 느린 동안(두 연결 모두 응답 5초 지연)에도 요청·인바운드 스레드는 브로커를 기다리지 않는다 "
          + "— 강퇴 요청은 제어 확인 상한에서 500으로 끝나고(1초 안), 채팅 SEND 20건은 3초 안에 다른 서버 "
          + "구독자에게 닿으며, 새 방 구독은 묶기 상한 뒤 2초 안에 RECEIPT를 받는다")
  void requestAndInboundThreadsDoNotWaitForSlowBroker() throws Exception {
    // 기본 프로파일에는 로컬 채팅 테이블을 만드는 빈이 없다 — 채팅을 저장하려면 테이블이 있어야 한다.
    new ChatLocalTableInitializer(
            s2.getBean(DynamoDbAsyncClient.class), s2.getBean(ChatDynamoDbConfig.Properties.class))
        .run(null);
    UUID host = UUID.randomUUID();
    String room = createRoomAs(s2, host, U1, U2, U3);
    String other = createRoom(s2, U1);
    StompTestClient watcher = connect(s1, U1);
    clients.add(watcher);
    subscribeRoom(watcher, room);
    StompTestClient sender = connect(s2, U2);
    clients.add(sender);
    subscribeRoom(sender, room);
    StompTestClient subscriber = connect(s2, U1);
    clients.add(subscriber);

    // 지연을 판정 상한보다 한참 길게 둔다 — 「브로커를 기다리지 않았다」와 느린 러너의 처리 시간이 갈린다.
    RabbitProxies.delayResponses(Link.CONSUME, 5000);
    RabbitProxies.delayResponses(Link.PUBLISH, 5000);
    AtomicLong kickMillis = new AtomicLong();
    CompletableFuture<HttpResponse<String>> kick =
        CompletableFuture.supplyAsync(
            () -> {
              long started = System.nanoTime();
              try {
                return post(
                    BridgeServers.port(s2),
                    "/v1/rooms/" + room + "/kick",
                    "{\"userId\": \"" + U3 + "\"}",
                    host);
              } catch (Exception e) {
                throw new IllegalStateException(e);
              } finally {
                kickMillis.set((System.nanoTime() - started) / 1_000_000);
              }
            });
    // 새 방 구독은 묶기를 기다리느라 그 연결의 인바운드 스레드를 최대 1초 쥔다 — 다른 연결의 SEND와 겹치게 따로 보낸다.
    CompletableFuture<Long> subscribed =
        CompletableFuture.supplyAsync(
            () -> {
              long started = System.nanoTime();
              try {
                subscriber.subscribeConfirmed("other", topic(other, "room"));
              } catch (Exception e) {
                throw new IllegalStateException(e);
              }
              return (System.nanoTime() - started) / 1_000_000;
            });
    // 한 사람이 20건을 몰아 보내므로 채팅 도배 한도를 풀어 둔다 — 정리에서 기본값으로 되돌린다.
    floodLimit(1_000, 100);
    long sendStarted = System.nanoTime();
    for (int i = 1; i <= 20; i++) {
      sender.sendTo(
          "/app/rooms/" + room + "/chat", "slow-broker-" + i, "{\"text\": \"m" + i + "\"}");
    }
    Awaitility.await()
        .atMost(Duration.ofSeconds(3).minusNanos(System.nanoTime() - sendStarted))
        .pollInterval(Duration.ofMillis(10))
        .until(() -> chatElements(watcher, room) == 20);
    long subscribeMillis = subscribed.get(10, TimeUnit.SECONDS);
    HttpResponse<String> kicked = kick.get(10, TimeUnit.SECONDS);

    assertThat(kicked.statusCode()).isEqualTo(500);
    assertThat(kickMillis.get()).isLessThanOrEqualTo(1000);
    assertThat(subscribeMillis).isLessThanOrEqualTo(2000);
  }

  private static int chatElements(StompTestClient client, String room) {
    int count = 0;
    for (String body : client.messages(topic(room, "chat"))) {
      count += BridgeTestKit.JSON.readTree(body).size();
    }
    return count;
  }

  @Test
  @DisplayName(
      "소비 연결이 응답 없이 끊기면 하트비트 두 번(10초 × 2)쯤 뒤에 connected{consume}가 0이 되고 WARN bridge.disconnected를 남긴다")
  void detectsSilentlyDeadConsumeConnection() {
    try (CapturedLogs logs = CapturedLogs.of(BridgeConnectionState.class)) {
      long started = System.nanoTime();
      RabbitProxies.swallow(Link.CONSUME);

      Awaitility.await()
          .atMost(Duration.ofSeconds(25))
          .until(() -> gauge(s2, "yris.bridge.connected", "connection", "consume") == 0);
      long detectedAfter = (System.nanoTime() - started) / 1_000_000;

      // 하트비트가 끊긴 것으로만 알 수 있다 — 그보다 빨리 알았다면 다른 이유로 끊긴 것이다.
      assertThat(detectedAfter).isBetween(10_000L, 25_000L);
      assertThat(logs.events())
          .anySatisfy(
              event -> {
                assertThat(event.level()).isEqualTo("WARN");
                assertThat(event.message()).isEqualTo("bridge.disconnected");
                assertThat(event.keyValues()).containsEntry("connection", "consume");
              });
      assertThat(gauge(s2, "yris.bridge.connected", "connection", "publish")).isEqualTo(1);
    }
  }

  @Test
  @DisplayName(
      "S2의 소비 연결이 끊긴 동안 S1에서 강퇴하면(회수 확인은 받는다) S2는 그 명령을 놓치지만, "
          + "다시 붙은 직후의 감사가 그 사용자의 그 방 구독을 거두고 you-were-kicked를 한 번 보낸다")
  void auditCatchesRevokeMissedWhileDisconnected() throws Exception {
    UUID host = UUID.randomUUID();
    String room = createRoomAs(s1, host, U3);
    StompTestClient kicked = connect(s2, U3);
    clients.add(kicked);
    kicked.keepAlive(Duration.ofSeconds(4));
    subscribeRoom(kicked, room);
    CountingAudit audit = s2.getBean(CountingAudit.class);
    int auditsBefore = audit.runNowCalls.get();

    RabbitProxies.cut(Link.CONSUME);
    Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> !state().consumeConnected());
    HttpResponse<String> kick =
        post(
            BridgeServers.port(s1),
            "/v1/rooms/" + room + "/kick",
            "{\"userId\": \"" + U3 + "\"}",
            host);
    Thread.sleep(500);
    long noticesWhileCut = kicked.count(roomNotice("you-were-kicked"));
    RabbitProxies.restore(Link.CONSUME);

    kicked.await(roomNotice("you-were-kicked"), Duration.ofSeconds(20));
    Thread.sleep(1500);
    assertThat(kick.statusCode()).as(kick.body()).isEqualTo(200);
    assertThat(noticesWhileCut).isZero();
    assertThat(kicked.count(roomNotice("you-were-kicked"))).isEqualTo(1);
    assertThat(s2.getBean(LocalSessionRegistry.class).connectionsInRoom(room)).isEmpty();
    assertThat(audit.runNowCalls.get() - auditsBefore).isEqualTo(1);
    assertThat(kicked.isOpen()).isTrue();
  }

  @Test
  @DisplayName(
      "발행 연결의 확인이 1초 늦으면 회수 발행은 확인 상한(150ms) 뒤 늦은 확인을 기다리지 않고 600ms 안에 예외로 돌아오고 "
          + "control.confirm{result=timeout}를 남기며, 강퇴 요청은 500으로 끝난다")
  void lateConfirmFailsRevokeAndKick() throws Exception {
    UUID host = UUID.randomUUID();
    String room = createRoomAs(s2, host, U2, U3);
    long timeoutsBefore =
        timerCount(s2, "yris.bridge.control.confirm", "kind", "revoke", "result", "timeout");

    // 지연을 상한보다 한참 길게 둬, 느린 러너에서도 「늦은 확인을 기다리지 않았다」와 처리 여유가 갈린다.
    RabbitProxies.delayResponses(Link.PUBLISH, 1000);
    long started = System.nanoTime();
    ControlPublishException failure =
        catchThrowableOfType(
            ControlPublishException.class,
            () -> s2.getBean(ControlPublisher.class).publishRevoke(room, U3));
    long took = (System.nanoTime() - started) / 1_000_000;
    HttpResponse<String> kick =
        post(
            BridgeServers.port(s2),
            "/v1/rooms/" + room + "/kick",
            "{\"userId\": \"" + U2 + "\"}",
            host);

    assertThat(failure).isNotNull();
    assertThat(failure.result()).isEqualTo("timeout");
    assertThat(took).isBetween(150L, 600L);
    assertThat(kick.statusCode()).isEqualTo(500);
    assertThat(
            timerCount(s2, "yris.bridge.control.confirm", "kind", "revoke", "result", "timeout")
                - timeoutsBefore)
        .isEqualTo(2);
  }
}
