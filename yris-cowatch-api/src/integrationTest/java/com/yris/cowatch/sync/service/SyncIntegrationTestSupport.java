package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.service.StubRoomFixtures;
import com.yris.cowatch.sync.repository.SyncRedisKeys;
import com.yris.cowatch.sync.repository.SyncTimerKind;
import com.yris.cowatch.testsupport.TestTokens;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 동기화 통합 테스트 공통 — {@code stub} 프로파일(방 도메인 고정 방 R1·R2·R3 + 실제 실시간 연결) + Testcontainers, 실제 STOMP
 * 클라이언트로 방장 보고를 보낸다(SPEC §4 「통합」). 방 도메인·실시간 연결은 develop의 실물이고 A 방 상태 hash도 방 도메인 스크립트가 쓴다.
 *
 * <p>테스트마다 RDS·Redis를 비우고 고정 방을 처음 상태로 되돌린다. 시각: Redis {@code TIME}은 멈출 수 없어 테스트가 읽은 Redis 지금을 N이라
 * 하고, 경과는 상태 hash의 시각({@code referenceAt}·{@code lastBroadcastAt})·예약 점수를 과거로 옮겨 흉내 낸다. 위치 기대값은
 * ±50ms다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("stub")
@Import({TestcontainersConfiguration.class, SyncTestBeans.class})
abstract class SyncIntegrationTestSupport {

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final String R1 = StubFixtures.R1;
  static final String R3 = StubFixtures.R3;
  static final UUID U1 = StubFixtures.U1;
  static final UUID U2 = StubFixtures.U2;
  static final UUID U3 = StubFixtures.U3;
  static final UUID U4 = StubFixtures.U4;
  static final UUID OUTSIDER = UUID.fromString("00000000-0000-7000-8000-000000000009");
  static final long TOLERANCE = 50;

  /** 「오지 않음」을 확인할 때 기다리는 시간. */
  static final Duration QUIET = Duration.ofMillis(600);

  private static final ThreadPoolTaskScheduler RECEIPT_SCHEDULER = new ThreadPoolTaskScheduler();

  static {
    RECEIPT_SCHEDULER.setDaemon(true);
    RECEIPT_SCHEDULER.initialize();
  }

  @LocalServerPort int port;
  @Autowired StringRedisTemplate redis;
  @Autowired DatabaseCleaner databaseCleaner;
  @Autowired StubRoomFixtures fixtures;
  @Autowired SyncTestBeans.TestCatalog catalog;
  @Autowired SyncTestBeans.SpyRoomAccess rooms;
  @Autowired SyncTestBeans.CapturingBus bus;
  @Autowired SyncTestBeans.EventRecorder events;
  @Autowired SyncTestBeans.FlakySyncRepository repository;
  @Autowired SyncTestBeans.QueueGauge queue;
  @Autowired SyncLoadMonitor load;
  @Autowired SyncTimerSweeper sweeper;
  @Autowired ApplicationEventPublisher publisher;
  @Autowired MeterRegistry meters;

  private final List<Client> clients = new ArrayList<>();
  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void resetState() {
    catalog.reset();
    rooms.reset();
    repository.reset();
    queue.reset();
    load.sample();
    databaseCleaner.clear();
    flushRedis();
    fixtures.reset();
    flushRedis();
    bus.published.clear();
    events.recorded.clear();
    catalog.reset();
    rooms.reset();
  }

  @AfterEach
  void disconnectAll() {
    clients.forEach(Client::close);
    clients.clear();
  }

  void flushRedis() {
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
  }

  // ---- 시각·키 ----

  /** 테스트가 읽은 Redis 지금(ms). */
  long now() {
    Long time = redis.execute((RedisCallback<Long>) c -> c.serverCommands().time());
    return time;
  }

  Map<Object, Object> state(String roomId) {
    return redis.opsForHash().entries(SyncRedisKeys.state(roomId));
  }

  String field(String roomId, String name) {
    Object value = redis.opsForHash().get(SyncRedisKeys.state(roomId), name);
    return value == null ? null : value.toString();
  }

  void hset(String roomId, String... fieldValues) {
    for (int i = 0; i < fieldValues.length; i += 2) {
      redis.opsForHash().put(SyncRedisKeys.state(roomId), fieldValues[i], fieldValues[i + 1]);
    }
  }

  void hdel(String roomId, String... fields) {
    redis.opsForHash().delete(SyncRedisKeys.state(roomId), (Object[]) fields);
  }

  Double score(String roomId, SyncTimerKind kind) {
    return redis.opsForZSet().score(SyncRedisKeys.TIMERS, kind.member(roomId));
  }

  void schedule(String roomId, SyncTimerKind kind, long score) {
    redis.opsForZSet().add(SyncRedisKeys.TIMERS, kind.member(roomId), score);
  }

  /** 그 방의 동기화 키(상태 hash·예약 원소 셋) 수. */
  long syncKeys(String roomId) {
    long count = Boolean.TRUE.equals(redis.hasKey(SyncRedisKeys.state(roomId))) ? 1 : 0;
    for (SyncTimerKind kind : SyncTimerKind.values()) {
      if (score(roomId, kind) != null) {
        count++;
      }
    }
    return count;
  }

  /** A 방 상태 hash를 지운다 — Redis에서 빠진 방. */
  void dropRoomInfo(String roomId) {
    redis.delete(SyncRedisKeys.roomInfo(roomId));
  }

  /**
   * 방 도메인이 그 방을 「끝난 방」으로 답하게 한다(RDS ENDED와 같은 답) — 방 찾기는 지금 스냅샷을 ENDED로 복사해 돌려주고, 방장 확인은 false, 방장
   * 버전은 {@code room-ended}. 실제로 끝내면 구독이 거둬져 조작이 핸들러에 닿지 않으므로 이렇게 흉내 낸다.
   */
  void findAnswersEnded(String roomId) {
    rooms.ended.add(roomId);
    RoomSnapshot live = rooms.delegate.find(roomId).orElseThrow();
    RoomSnapshot ended =
        new RoomSnapshot(
            live.roomId(),
            live.title(),
            RoomStatus.ENDED,
            live.visibility(),
            live.anime(),
            live.episodeRange(),
            live.host(),
            live.hostVersion(),
            0,
            null,
            live.createdAt(),
            Instant.now(),
            null,
            null,
            null,
            null,
            null);
    rooms.findOverride = id -> id.equals(roomId) ? Optional.of(ended) : rooms.delegate.find(id);
  }

  // ---- 상태 만들기 ----

  /** 상태를 만든다 — 참여자의 조회 REST(상태가 없는 열린 방이면 만든다). */
  void ensureState(String roomId, UUID member) throws Exception {
    assertThat(getSync(roomId, member).statusCode()).isEqualTo(200);
  }

  /** 지금 회차를 A1의 그 회차로 바꾼다(번호 = ID − 4126). 넷플릭스 방이라 영상은 새 칸·옛 칸 둘 다(FDH-409 §3.7). */
  void onEpisode(String roomId, long id) {
    hset(
        roomId,
        "episode",
        "{\"cowatchEpisodeId\":%d,\"season\":2,\"episode\":%d}".formatted(id, id - 4126),
        "videoId",
        "8100" + id,
        "netflixVideoId",
        "8100" + id,
        "runtimeMs",
        "1560000",
        "final",
        id == 4138 ? "1" : "0");
  }

  void playing(String roomId, long positionMs, long referenceAt) {
    hset(
        roomId,
        "status",
        "PLAYING",
        "positionMs",
        Long.toString(positionMs),
        "referenceAt",
        Long.toString(referenceAt));
  }

  void paused(String roomId, long positionMs, long referenceAt) {
    hset(
        roomId,
        "status",
        "PAUSED",
        "positionMs",
        Long.toString(positionMs),
        "referenceAt",
        Long.toString(referenceAt));
  }

  /**
   * 기본 보고 상태(SPEC §4) — 방장 신호 있음, 마지막 보고 (방장 버전 0, 순번 10), 교체 직후 횟수 없음, 보고 간격은 지금 재생 상태의 값, 마지막 방송은
   * N − 5,000.
   */
  void reportState(String roomId) {
    hset(
        roomId,
        "hostReporting",
        "1",
        "reportHostVersion",
        "0",
        "reportSeq",
        "10",
        "reportIntervalMs",
        "PLAYING".equals(field(roomId, "status")) ? "5000" : "30000",
        "lastBroadcastAt",
        Long.toString(now() - 5_000));
    hdel(roomId, "fastReportsLeft");
  }

  /** R1 상태를 만들고 4131 재생 중(위치 724,000을 3초 전에 받음)·기본 보고 상태로 둔다. */
  void r1Playing4131() throws Exception {
    ensureState(R1, U2);
    onEpisode(R1, 4131);
    playing(R1, 724_000, now() - 3_000);
    reportState(R1);
  }

  /**
   * 보고 본문 — 방장 버전 0, 영상은 그 회차 영상.
   *
   * @param cause 보고 원인
   * @param seq 순번
   * @param status 재생 상태
   * @param positionMs 위치
   * @param episodeId 보고자가 아는 방 회차
   */
  static String report(String cause, long seq, String status, long positionMs, long episodeId) {
    return report(cause, seq, 0, status, positionMs, episodeId, "8100" + episodeId);
  }

  static String report(
      String cause,
      long seq,
      long hostVersion,
      String status,
      long positionMs,
      long episodeId,
      String netflixVideoId) {
    return ("{\"type\":\"report\",\"seq\":%d,\"hostVersion\":%d,\"cowatchEpisodeId\":%d,"
            + "\"netflixVideoId\":\"%s\",\"positionMs\":%d,\"status\":\"%s\",\"cause\":\"%s\"}")
        .formatted(seq, hostVersion, episodeId, netflixVideoId, positionMs, status, cause);
  }

  /** 그 방 회차 ID. */
  long episodeId(String roomId) {
    return JSON.readTree(field(roomId, "episode")).get("cowatchEpisodeId").asLong();
  }

  /** 그 방 침묵 예약 점수. 없으면 null. */
  Long silence(String roomId) {
    Double value = score(roomId, SyncTimerKind.SILENCE);
    return value == null ? null : value.longValue();
  }

  /** 그 방 방송 중 그 원인. */
  List<SyncWireState> broadcasts(String roomId, String cause) {
    return bus.sync(roomId).stream().filter(s -> cause.equals(s.cause())).toList();
  }

  /** 방을 만든다 — 방 도메인 생성 REST. 생성 사건이 동기화 초기 상태를 만든다. */
  String createRoom(UUID host, long titleId, long start, long end) throws Exception {
    HttpResponse<String> response =
        http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/rooms"))
                .header("Authorization", "Bearer " + TestTokens.access(host))
                .header("Content-Type", "application/json")
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        """
                        {"title": "싱크 시험 방", "visibility": "PUBLIC", "cowatchTitleId": %d,
                         "episodeRange": {"startCowatchEpisodeId": %d, "endCowatchEpisodeId": %d}}
                        """
                            .formatted(titleId, start, end)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return JSON.readTree(response.body()).get("roomId").asString();
  }

  /**
   * 방 OTT를 정해 방을 만든다(FDH-409).
   *
   * @param provider 요청 {@code provider} JSON 값(예: {@code "\"TVING\""}). null이면 칸을 싣지 않는다
   */
  String createRoom(UUID host, long titleId, long start, long end, String provider)
      throws Exception {
    HttpResponse<String> response =
        post(
            "/v1/rooms",
            host,
            """
            {"title": "싱크 시험 방", "visibility": "PUBLIC", "cowatchTitleId": %d,
             "episodeRange": {"startCowatchEpisodeId": %d, "endCowatchEpisodeId": %d}%s}
            """
                .formatted(
                    titleId, start, end, provider == null ? "" : ", \"provider\": " + provider));
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return JSON.readTree(response.body()).get("roomId").asString();
  }

  /** 새 모양 보고 본문 — 방장 버전 0, {@code provider}·{@code videoId}(FDH-409 §3.6). */
  static String ottReport(
      String cause,
      long seq,
      String status,
      long positionMs,
      long episodeId,
      String provider,
      String videoId) {
    return ("{\"type\":\"report\",\"seq\":%d,\"hostVersion\":0,\"cowatchEpisodeId\":%d,"
            + "\"provider\":\"%s\",\"videoId\":\"%s\",\"positionMs\":%d,\"status\":\"%s\","
            + "\"cause\":\"%s\"}")
        .formatted(seq, episodeId, provider, videoId, positionMs, status, cause);
  }

  HttpResponse<String> createRoomResponse(UUID host, long titleId, long start, long end)
      throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/rooms"))
            .header("Authorization", "Bearer " + TestTokens.access(host))
            .header("Content-Type", "application/json")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    """
                    {"title": "싱크 시험 방", "visibility": "PUBLIC", "cowatchTitleId": %d,
                     "episodeRange": {"startCowatchEpisodeId": %d, "endCowatchEpisodeId": %d}}
                    """
                        .formatted(titleId, start, end)))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  HttpResponse<String> getSync(String roomId, UUID userOrNull) throws Exception {
    return get("/v1/rooms/" + roomId + "/sync", userOrNull);
  }

  HttpResponse<String> get(String path, UUID userOrNull) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (userOrNull != null) {
      request.header("Authorization", "Bearer " + TestTokens.access(userOrNull));
    }
    return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
  }

  HttpResponse<String> post(String path, UUID user, String body) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + TestTokens.access(user))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  /** 지표 값 — 아직 없으면 0. */
  double counter(String name, String... tags) {
    Counter counter = meters.find(name).tags(tags).counter();
    return counter == null ? 0 : counter.count();
  }

  // ---- STOMP ----

  /** 사용자 하나로 접속하고 오류 큐와 그 방 동기화 토픽을 구독한다(구독해야 그 방에 보낼 수 있다). 오류 큐는 「오류 프레임 0」을 보려고 구독한다. */
  Client connect(UUID userId, String roomId) throws Exception {
    WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
    stomp.setMessageConverter(new SimpleMessageConverter());
    stomp.setTaskScheduler(RECEIPT_SCHEDULER);
    StompHeaders connectHeaders = new StompHeaders();
    connectHeaders.add("Authorization", "Bearer " + TestTokens.access(userId));
    StompSession session =
        stomp
            .connectAsync(
                "ws://localhost:" + port + "/ws",
                new WebSocketHttpHeaders(),
                connectHeaders,
                new StompSessionHandlerAdapter() {})
            .get(5, TimeUnit.SECONDS);
    session.setAutoReceipt(true);
    Client client = new Client(session);
    clients.add(client);
    client.subscribe("/user/queue/errors", client.errors);
    client.subscribe("/topic/rooms/" + roomId + "/sync", client.sync);
    return client;
  }

  /** 브로커를 거쳐 클라이언트에 닿을 때까지 기다린다. */
  static void awaitUntil(Duration limit, java.util.concurrent.Callable<Boolean> condition) {
    Awaitility.await().atMost(limit).pollInterval(Duration.ofMillis(10)).until(condition);
  }

  /** STOMP 연결 하나. */
  static final class Client {

    final StompSession session;
    final BlockingQueue<JsonNode> errors = new LinkedBlockingQueue<>();
    final BlockingQueue<JsonNode> sync = new LinkedBlockingQueue<>();

    Client(StompSession session) {
      this.session = session;
    }

    void subscribe(String destination, BlockingQueue<JsonNode> sink) throws InterruptedException {
      CountDownLatch registered = new CountDownLatch(1);
      session.subscribe(destination, handler(sink)).addReceiptTask(registered::countDown);
      assertThat(registered.await(5, TimeUnit.SECONDS)).as("RECEIPT for " + destination).isTrue();
    }

    /** 보고 하나 — 헤더 {@code x-request-id} 없이. */
    void send(String roomId, String body) {
      send(roomId, null, body);
    }

    /** 보고 하나 — {@code requestId}가 null이면 헤더를 싣지 않는다. */
    void send(String roomId, String requestId, String body) {
      StompHeaders headers = new StompHeaders();
      headers.setDestination("/app/rooms/" + roomId + "/sync");
      headers.set("content-type", "application/json");
      if (requestId != null) {
        headers.set("x-request-id", requestId);
      }
      session.send(headers, body.getBytes(StandardCharsets.UTF_8));
    }

    JsonNode nextError() throws InterruptedException {
      return errors.poll(5, TimeUnit.SECONDS);
    }

    JsonNode nextSync() throws InterruptedException {
      return sync.poll(5, TimeUnit.SECONDS);
    }

    void close() {
      if (session.isConnected()) {
        session.disconnect();
      }
    }

    private static StompFrameHandler handler(BlockingQueue<JsonNode> sink) {
      return new StompFrameHandler() {
        @Override
        public Type getPayloadType(StompHeaders headers) {
          return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
          sink.add(JSON.readTree((byte[]) payload));
        }
      };
    }
  }
}
