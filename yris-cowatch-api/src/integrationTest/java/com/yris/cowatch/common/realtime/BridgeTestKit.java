package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.event.rabbit.BridgeConnectionState;
import com.yris.cowatch.common.event.rabbit.BridgeTopology;
import com.yris.cowatch.testsupport.TestTokens;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import org.awaitility.Awaitility;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 브리지 통합 테스트가 같이 쓰는 도구 — 방 만들기, STOMP 접속, 브로커 조회, 지표 읽기. */
final class BridgeTestKit {

  static final JsonMapper JSON = JsonMapper.builder().build();

  /** 「오지 않음」을 확인할 때 기다리는 시간. */
  static final Duration QUIET = Duration.ofMillis(600);

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  private BridgeTestKit() {}

  /**
   * 브로커의 바인딩 하나.
   *
   * @param source 익스체인지
   * @param destination 큐
   * @param routingKey 라우팅 키
   */
  record BrokerBinding(String source, String destination, String routingKey) {}

  /** 새 공개방을 만들고(방장은 새 사용자) 받은 사용자들을 참여시킨다. */
  static String createRoom(ConfigurableApplicationContext server, UUID... members)
      throws Exception {
    return createRoomAs(server, UUID.randomUUID(), members);
  }

  /** 그 사용자를 방장으로 새 공개방을 만들고 받은 사용자들을 참여시킨다. */
  static String createRoomAs(ConfigurableApplicationContext server, UUID host, UUID... members)
      throws Exception {
    int port = BridgeServers.port(server);
    HttpResponse<String> created =
        post(
            port,
            "/v1/rooms",
            """
            {"title": "브리지", "visibility": "PUBLIC", "cowatchTitleId": 17,
             "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
            """,
            host);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
    String roomId = JSON.readTree(created.body()).get("roomId").asString();
    for (UUID member : members) {
      assertThat(post(port, "/v1/rooms/" + roomId + "/join", "", member).statusCode())
          .isEqualTo(200);
    }
    return roomId;
  }

  static HttpResponse<String> post(int port, String path, String json, UUID userId)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json));
    if (userId != null) {
      request.header("Authorization", "Bearer " + TestTokens.access(userId));
    }
    return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  /** 그 서버에 사용자로 접속하고 개인 큐 둘을 구독한다. */
  static StompTestClient connect(ConfigurableApplicationContext server, UUID userId)
      throws Exception {
    StompTestClient client = StompTestClient.open(BridgeServers.port(server));
    assertThat(client.connect(TestTokens.access(userId)).command()).isEqualTo("CONNECTED");
    client.subscribeConfirmed("errors", Destinations.USER_ERRORS);
    client.subscribeConfirmed("notices", Destinations.USER_ROOM);
    return client;
  }

  /** 그 방의 세 목적지(room·sync·chat)를 구독한다 — 구독 id는 방 끝 네 글자와 도메인을 잇는다. */
  static void subscribeRoom(StompTestClient client, String roomId) throws Exception {
    String suffix = roomId.substring(roomId.length() - 4);
    for (String domain : List.of("room", "sync", "chat")) {
      client.subscribeConfirmed(suffix + "-" + domain, topic(roomId, domain));
    }
  }

  /**
   * 접속 상태가 구독·해제 때마다 방 토픽에 내는 시청자 수 알림인지 — 서버 간 브리지 테스트는 자기가 낸 방 이벤트만 센다. 브리지는 이벤트 이름을 가리지 않으므로
   * 테스트가 내는 방 이벤트는 이 이름을 쓰지 않는다.
   */
  static boolean presenceNotice(String body) {
    return body.contains("\"type\":\"room.viewer-count\"");
  }

  /** 그 방 토픽으로 온 본문 중 접속 상태 알림을 뺀 것. */
  static List<String> roomEvents(StompTestClient client, String roomId) {
    return client.messages(topic(roomId, "room")).stream()
        .filter(body -> !presenceNotice(body))
        .toList();
  }

  /** 그 방 토픽으로 온 접속 상태 알림 밖의 프레임. */
  static Predicate<StompTestClient.Frame> roomEvent(String roomId) {
    return f ->
        f.is("MESSAGE")
            && topic(roomId, "room").equals(f.header("destination"))
            && !presenceNotice(f.body());
  }

  static String topic(String roomId, String domain) {
    return "/topic/rooms/" + roomId + "/" + domain;
  }

  static BridgeTopology topology(ConfigurableApplicationContext server) {
    return server.getBean(BridgeTopology.class);
  }

  /** 두 연결이 모두 붙을 때까지 기다린다. */
  static void awaitConnected(ConfigurableApplicationContext server) {
    BridgeConnectionState state = server.getBean(BridgeConnectionState.class);
    Awaitility.await()
        .atMost(Duration.ofSeconds(20))
        .until(
            () ->
                state.consumeConnected()
                    && state.publish() == BridgeConnectionState.Publish.CONNECTED);
  }

  /** 브로커의 바인딩 전부(기본 익스체인지의 암묵 바인딩 제외). */
  static List<BrokerBinding> bindings() {
    List<BrokerBinding> bindings = new ArrayList<>();
    for (JsonNode row : rows("list_bindings", "source_name", "destination_name", "routing_key")) {
      if (!row.get("source_name").asString().isEmpty()) {
        bindings.add(
            new BrokerBinding(
                row.get("source_name").asString(),
                row.get("destination_name").asString(),
                row.get("routing_key").asString()));
      }
    }
    return bindings;
  }

  /** 그 서버의 큐로 간 방 바인딩의 라우팅 키. */
  static List<String> roomKeys(ConfigurableApplicationContext server, String roomId) {
    BridgeTopology topology = topology(server);
    return bindings().stream()
        .filter(
            binding ->
                binding.source().equals(BridgeTopology.ROOMS_EXCHANGE)
                    && (binding.destination().equals(topology.realtimeQueue())
                        || binding.destination().equals(topology.controlQueue()))
                    && binding.routingKey().endsWith(roomId))
        .map(
            binding ->
                binding.destination().substring(binding.destination().lastIndexOf('.') + 1)
                    + ":"
                    + binding.routingKey())
        .sorted()
        .toList();
  }

  /**
   * 큐 하나의 길이.
   *
   * @param ready 큐에 쌓여 아직 소비자에게 가지 않은 수 — 길이 상한이 세는 수다
   * @param unacknowledged 소비자에게 갔지만 아직 확인되지 않은 수
   */
  record QueueDepth(long ready, long unacknowledged) {}

  /** 그 큐의 길이 — 큐가 없으면 null. */
  static QueueDepth queueDepth(String queue) {
    for (JsonNode row : rows("list_queues", "name", "messages_ready", "messages_unacknowledged")) {
      if (queue.equals(row.get("name").asString())) {
        return new QueueDepth(
            row.get("messages_ready").asLong(), row.get("messages_unacknowledged").asLong());
      }
    }
    return null;
  }

  /** 브로커에 있는 큐 이름 전부. */
  static List<String> queueNames() {
    List<String> names = new ArrayList<>();
    for (JsonNode row : rows("list_queues", "name")) {
      names.add(row.get("name").asString());
    }
    return names;
  }

  /** 큐·익스체인지 인수({@code [이름, 형, 값]} 목록)를 이름 → 값으로 편다. */
  static Map<String, Object> arguments(JsonNode row) {
    Map<String, Object> arguments = new TreeMap<>();
    for (JsonNode argument : row.get("arguments")) {
      JsonNode value = argument.get(2);
      arguments.put(
          argument.get(0).asString(),
          value.isNumber() ? (Object) value.asLong() : value.asString());
    }
    return arguments;
  }

  /**
   * 브로커 연결마다 열린 채널 수 — 열쇠는 클라이언트가 준 연결 이름({@code cowatch-api-…})이다. 이름이 같은 연결이 둘이면 실패한다.
   *
   * <p>같은 JVM의 다른 컨텍스트도 같은 브로커에 붙어 있으므로, 보는 쪽이 자기 서버의 이름으로 골라 읽는다.
   */
  static Map<String, Integer> channelsByConnection() {
    return channelsByConnection(true);
  }

  /** 이름이 같은 연결의 채널을 합쳐 센다 — 연결이 끊겼다 다시 붙는 사이에 옛 연결과 새 연결이 잠깐 함께 보일 수 있다. */
  static Map<String, Integer> channelsByConnectionName() {
    return channelsByConnection(false);
  }

  private static Map<String, Integer> channelsByConnection(boolean unique) {
    Map<String, String> nameOfPid = new HashMap<>();
    Map<String, Integer> channels = new TreeMap<>();
    for (JsonNode row : rows("list_connections", "pid", "client_properties")) {
      for (JsonNode property : row.get("client_properties")) {
        if ("connection_name".equals(property.get(0).asString())) {
          String name = property.get(2).asString();
          nameOfPid.put(row.get("pid").asString(), name);
          Integer previous = channels.putIfAbsent(name, 0);
          if (unique) {
            assertThat(previous).as("이름이 같은 연결: %s", name).isNull();
          }
        }
      }
    }
    for (JsonNode row : rows("list_channels", "connection", "number")) {
      String name = nameOfPid.get(row.get("connection").asString());
      if (name != null) {
        channels.merge(name, 1, Integer::sum);
      }
    }
    return channels;
  }

  /** {@code rabbitmqctl list_*}의 JSON 출력. */
  static JsonNode rows(String command, String... columns) {
    String[] arguments = new String[columns.length + 4];
    arguments[0] = "--quiet";
    arguments[1] = "--formatter";
    arguments[2] = "json";
    arguments[3] = command;
    System.arraycopy(columns, 0, arguments, 4, columns.length);
    return JSON.readTree(TestcontainersConfiguration.rabbitCtl(arguments));
  }

  static double counter(ConfigurableApplicationContext server, String name, String... tags) {
    Counter counter = server.getBean(MeterRegistry.class).find(name).tags(tags).counter();
    return counter == null ? 0 : counter.count();
  }

  static double gauge(ConfigurableApplicationContext server, String name, String... tags) {
    return server.getBean(MeterRegistry.class).get(name).tags(tags).gauge().value();
  }

  static long timerCount(ConfigurableApplicationContext server, String name, String... tags) {
    var timer = server.getBean(MeterRegistry.class).find(name).tags(tags).timer();
    return timer == null ? 0 : timer.count();
  }
}
