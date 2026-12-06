package com.yris.cowatch.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.chat.service.FloodConfigRefresher;
import com.yris.cowatch.common.config.ChatDynamoDbConfig;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.repository.KickOutcome;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.testsupport.TestTokens;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketExtension;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 채팅 통합 테스트 공통 — stub 프로파일(방 담당 대체 구현 + 임시 실시간 연결) + Testcontainers Redis·DynamoDB Local, 실제
 * WebSocket으로 STOMP를 주고받는다.
 *
 * <p>테스트마다 채팅 테이블·Redis를 비우고 대체 구현의 고정 방을 처음 상태로, 도배 설정 행을 기본값으로 되돌린다. 구독은 RECEIPT를 받은 뒤에
 * 돌려주므로, 구독 직후 보낸 메시지를 놓치지 않는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("stub")
@Import(TestcontainersConfiguration.class)
abstract class ChatIntegrationTestSupport {

  static final JsonMapper JSON = JsonMapper.builder().build();

  /** 클라이언트가 RECEIPT를 기다리는 데 쓴다. */
  private static final ThreadPoolTaskScheduler RECEIPT_SCHEDULER = new ThreadPoolTaskScheduler();

  static {
    RECEIPT_SCHEDULER.setDaemon(true);
    RECEIPT_SCHEDULER.initialize();
  }

  /** "오지 않음"을 확인할 때 기다리는 시간. */
  static final Duration QUIET = Duration.ofMillis(800);

  @LocalServerPort int port;
  @Autowired DynamoDbAsyncClient dynamoDb;
  @Autowired ChatDynamoDbConfig.Properties tables;
  @Autowired StringRedisTemplate redis;
  @Autowired RoomRedisRepository roomRedis;
  @Autowired JdbcTemplate jdbc;
  @Autowired FloodConfigRefresher floodConfigRefresher;

  private final List<Client> clients = new ArrayList<>();
  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void resetState() throws Exception {
    assertThat(post("/stub/reset", "").statusCode()).isEqualTo(200);
    // 행을 먼저 되돌린다 — 백그라운드 복사가 앞 테스트의 완화 값을 Redis에 다시 쓰지 않게.
    jdbc.update( // [비공개] 운영 값은 공개 저장소에서 제외
        """
        INSERT INTO chat_flood_config (id, window_ms, max_count) VALUES (1, 0, 0)
        ON CONFLICT (id) DO UPDATE SET window_ms = 0, max_count = 0
        """);
    redis.execute(
        (org.springframework.data.redis.core.RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
    for (Map<String, AttributeValue> item : scanAll()) {
      dynamoDb
          .deleteItem(
              d ->
                  d.tableName(tables.tableName())
                      .key(
                          Map.of("roomId", item.get("roomId"), "messageId", item.get("messageId"))))
          .join();
    }
  }

  @AfterEach
  void disconnectAll() {
    clients.forEach(Client::close);
    clients.clear();
  }

  /**
   * 도배 한도를 바꾼다 — 설정 행을 고치고 복사를 한 번 돌린다. 운영자 변경과 같은 경로라 1분 주기 복사가 끼어도 같은 값이다.
   *
   * @param windowMs 제한 시간(ms)
   * @param maxCount 제한 시간 안 수락 한도
   */
  void floodLimit(int windowMs, int maxCount) {
    jdbc.update(
        "UPDATE chat_flood_config SET window_ms = ?, max_count = ? WHERE id = 1",
        windowMs,
        maxCount);
    floodConfigRefresher.refresh();
  }

  /** 사용자 하나로 접속하고 개인 큐 둘(오류·방 알림)을 구독한다. */
  Client connect(UUID userId) throws Exception {
    return open(TestTokens.access(userId), null);
  }

  /**
   * 사용자 하나로 접속하고 개인 큐 둘(오류·방 알림)을 구독한다.
   *
   * @param forwardedFor 핸드셰이크 {@code X-Forwarded-For} — null이면 싣지 않는다
   */
  Client connect(UUID userId, String forwardedFor) throws Exception {
    return open(TestTokens.access(userId), forwardedFor);
  }

  /** 액세스 토큰으로 접속하고 개인 큐 둘(오류·방 알림)을 구독한다. */
  Client connectWithToken(String accessToken) throws Exception {
    return open(accessToken, null);
  }

  /**
   * 핸드셰이크·CONNECT 헤더를 더 실어 접속하고 개인 큐 둘을 구독한다.
   *
   * @param handshake 핸드셰이크 헤더(Origin·Sec-GPC 등)
   * @param connect CONNECT 네이티브 헤더(방문자 번호·기록 거부 등)
   */
  Client connect(UUID userId, Map<String, String> handshake, Map<String, String> connect)
      throws Exception {
    return open(TestTokens.access(userId), null, handshake, connect);
  }

  private Client open(String accessToken, String forwardedFor) throws Exception {
    return open(accessToken, forwardedFor, Map.of(), Map.of());
  }

  private Client open(
      String accessToken,
      String forwardedFor,
      Map<String, String> handshake,
      Map<String, String> connect)
      throws Exception {
    CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
    WebSocketStompClient stomp = new WebSocketStompClient(closeStatusRecorder(closed));
    stomp.setMessageConverter(new SimpleMessageConverter());
    stomp.setTaskScheduler(RECEIPT_SCHEDULER);
    StompHeaders connectHeaders = new StompHeaders();
    connectHeaders.add("Authorization", "Bearer " + accessToken);
    connect.forEach(connectHeaders::add);
    WebSocketHttpHeaders handshakeHeaders = new WebSocketHttpHeaders();
    handshake.forEach(handshakeHeaders::add);
    if (forwardedFor != null) {
      handshakeHeaders.add("X-Forwarded-For", forwardedFor);
    }
    StompSession session =
        stomp
            .connectAsync(
                "ws://localhost:" + port + "/ws",
                handshakeHeaders,
                connectHeaders,
                new StompSessionHandlerAdapter() {})
            .get(5, TimeUnit.SECONDS);
    session.setAutoReceipt(true);
    Client client = new Client(session, closed);
    clients.add(client);
    client.subscribe("/user/queue/errors", client.errors);
    client.subscribe("/user/queue/room", client.room);
    return client;
  }

  /** WebSocket 종료 코드를 받아 둔다 — STOMP 세션은 종료 코드를 보여주지 않는다. */
  private static StandardWebSocketClient closeStatusRecorder(
      CompletableFuture<CloseStatus> closed) {
    return new StandardWebSocketClient() {
      @Override
      protected CompletableFuture<WebSocketSession> executeInternal(
          WebSocketHandler handler,
          HttpHeaders headers,
          URI uri,
          List<String> subProtocols,
          List<WebSocketExtension> extensions,
          Map<String, Object> attributes) {
        return super.executeInternal(
            new WebSocketHandlerDecorator(handler) {
              @Override
              public void afterConnectionClosed(WebSocketSession session, CloseStatus status)
                  throws Exception {
                closed.complete(status);
                super.afterConnectionClosed(session, status);
              }
            },
            headers,
            uri,
            subProtocols,
            extensions,
            attributes);
      }
    };
  }

  /** 방의 채팅 테이블 항목 전부. */
  List<Map<String, AttributeValue>> items(String roomId) {
    return scanAll().stream().filter(i -> i.get("roomId").s().equals(roomId)).toList();
  }

  List<Map<String, AttributeValue>> scanAll() {
    return dynamoDb.scan(s -> s.tableName(tables.tableName()).consistentRead(true)).join().items();
  }

  /** 재전송 확인 키. */
  String idempotencyKey(String roomId, UUID userId, String requestId) {
    return "cowatch:chat:room:" + roomId + ":req:" + userId + ":" + requestId;
  }

  HttpResponse<String> getMessages(String roomId, UUID userIdOrNull) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(
            URI.create("http://localhost:" + port + "/v1/rooms/" + roomId + "/messages"));
    if (userIdOrNull != null) {
      request.header("Authorization", "Bearer " + TestTokens.access(userIdOrNull));
    }
    return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
  }

  /**
   * Redis 방 상태에서만 강퇴한다 — 강퇴 스크립트를 방장 U1로 직접 돌린다. 강퇴 사건·세션 회수는 없다.
   *
   * <p>「구독 검사를 통과한 직후 강퇴가 처리돼 구독이 남은」 경우를 만드는 데 쓴다. 강퇴 입구를 부르면 회수가 구독을 거둬 그 경우가 사라진다.
   */
  void markKicked(String roomId, UUID userId) {
    assertThat(roomRedis.kick(roomId, StubFixtures.U1, userId)).isEqualTo(KickOutcome.KICKED);
  }

  HttpResponse<String> post(String path, String json) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  /** STOMP 연결 하나와 받은 채팅 원소·오류. */
  static final class Client {

    final StompSession session;
    final BlockingQueue<JsonNode> chat = new LinkedBlockingQueue<>();

    /** 받은 채팅 프레임(배열)마다 원소 수 — 100ms 묶음 확인용. */
    final List<Integer> chatFrameSizes = new CopyOnWriteArrayList<>();

    final BlockingQueue<JsonNode> errors = new LinkedBlockingQueue<>();

    /** 그 세션에만 온 방 알림({@code you-were-kicked}·한 세션 {@code room.ended}). */
    final BlockingQueue<JsonNode> room = new LinkedBlockingQueue<>();

    /** 서버가 연결을 닫으면 그 종료 코드로 완료된다. */
    final CompletableFuture<CloseStatus> closed;

    Client(StompSession session, CompletableFuture<CloseStatus> closed) {
      this.session = session;
      this.closed = closed;
    }

    /** 서버가 연결을 닫을 때까지 기다려 종료 코드를 돌려준다. */
    int closeCode() throws Exception {
      return closed.get(5, TimeUnit.SECONDS).getCode();
    }

    /** 방 채팅을 구독하고 등록 확인(RECEIPT)까지 기다린다. 받은 배열은 원소 단위로 {@link #chat}에 쌓인다. */
    Client subscribeChat(String roomId) throws InterruptedException {
      subscribe("/topic/rooms/" + roomId + "/chat", chat);
      return this;
    }

    /** 구독을 보내기만 하고 확인을 기다리지 않는다 — 거절될 구독용. */
    void subscribeChatWithoutReceipt(String roomId) {
      session.subscribe("/topic/rooms/" + roomId + "/chat", handler(chat));
    }

    void subscribe(String destination, BlockingQueue<JsonNode> sink) throws InterruptedException {
      CountDownLatch registered = new CountDownLatch(1);
      session.subscribe(destination, handler(sink)).addReceiptTask(registered::countDown);
      assertThat(registered.await(5, TimeUnit.SECONDS)).as("RECEIPT for " + destination).isTrue();
    }

    /** 본문을 그대로 보낸다. {@code requestId}가 null이면 헤더를 싣지 않는다. */
    void send(String roomId, String requestId, String body) {
      StompHeaders headers = new StompHeaders();
      headers.setDestination("/app/rooms/" + roomId + "/chat");
      headers.set("content-type", "application/json");
      if (requestId != null) {
        headers.set("x-request-id", requestId);
      }
      session.send(headers, body.getBytes(StandardCharsets.UTF_8));
    }

    void sendText(String roomId, String requestId, String text) {
      send(roomId, requestId, JSON.writeValueAsString(Map.of("text", text)));
    }

    JsonNode nextChat() throws InterruptedException {
      return chat.poll(5, TimeUnit.SECONDS);
    }

    JsonNode nextError() throws InterruptedException {
      return errors.poll(5, TimeUnit.SECONDS);
    }

    JsonNode nextRoomNotice() throws InterruptedException {
      return room.poll(5, TimeUnit.SECONDS);
    }

    /** 강퇴·종료·거절은 연결을 닫지 않는다 — 잠시 기다려도 열려 있는지 본다. */
    void assertStaysOpen() throws InterruptedException {
      Thread.sleep(300);
      assertThat(closed).isNotDone();
      assertThat(session.isConnected()).isTrue();
    }

    void close() {
      if (session.isConnected()) {
        session.disconnect();
      }
    }

    private StompFrameHandler handler(BlockingQueue<JsonNode> sink) {
      return new StompFrameHandler() {
        @Override
        public Type getPayloadType(StompHeaders headers) {
          return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
          JsonNode node = JSON.readTree((byte[]) payload);
          if (node.isArray()) {
            if (sink == chat) {
              chatFrameSizes.add(node.size());
            }
            node.forEach(sink::add);
          } else {
            sink.add(node);
          }
        }
      };
    }
  }
}
