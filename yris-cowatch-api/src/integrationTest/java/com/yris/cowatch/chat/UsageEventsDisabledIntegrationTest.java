package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.common.realtime.ConnectionInfo;
import com.yris.cowatch.slacknotify.service.SlackNotifier;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.messaging.SessionConnectEvent;
import tools.jackson.databind.JsonNode;

/**
 * 이용 사건 기록을 끈 서버 — 헤더 허용·요청 처리·연결·방송은 켠 서버와 같고 사건 줄만 하나도 없다.
 *
 * <p>통합 테스트 설정은 기록을 켜 두므로 여기서 다시 끈다. 사전 요청을 보려고 CORS 목록을 운영 웹 주소로 둔다. 시스템 계정 표시가 기록 끄기와 따로
 * 채워지는지(FDH-336) 보려고 Slack 웹훅을 로컬 HTTP 서버로 두고, 받아들인 CONNECT의 세션 속성을 모은다.
 */
@TestPropertySource(
    properties = {"yris.usage-events.enabled=false", "yris.cors.allowed-origins=https://yris.live"})
@Import(UsageEventsDisabledIntegrationTest.ConnectAttributes.class)
class UsageEventsDisabledIntegrationTest extends ChatIntegrationTestSupport {

  private static final UUID VISITOR = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");
  private static final BlockingQueue<String> SLACK = new LinkedBlockingQueue<>();
  private static final HttpServer WEBHOOK = startWebhook();

  private final HttpClient rest = HttpClient.newHttpClient();

  @Autowired SlackNotifier slackNotifier;
  @Autowired ConnectAttributes connectAttributes;

  @DynamicPropertySource
  static void webhook(DynamicPropertyRegistry registry) {
    registry.add(
        "yris.slack-notify.webhook-url",
        () -> "http://127.0.0.1:" + WEBHOOK.getAddress().getPort() + "/hook");
  }

  @AfterAll
  static void stopWebhook() {
    WEBHOOK.stop(0);
  }

  @AfterEach
  void switchesOff() {
    jdbc.update(
        "UPDATE slack_notify_config"
            + " SET chat_enabled = false, room_enabled = false, join_enabled = false WHERE id = 1");
    ReflectionTestUtils.setField(slackNotifier, "switchReadAt", null);
  }

  /** 받아들인 CONNECT의 세션 속성 — 접속 인증이 넣은 값을 그 맵 그대로 본다. */
  @TestConfiguration
  static class ConnectAttributes {

    final List<Map<String, Object>> sessions = new CopyOnWriteArrayList<>();

    @EventListener
    void onConnect(SessionConnectEvent event) {
      Map<String, Object> attributes =
          SimpMessageHeaderAccessor.getSessionAttributes(event.getMessage().getHeaders());
      if (attributes != null) {
        sessions.add(attributes);
      }
    }
  }

  @Test
  @DisplayName(
      "FDH-336 케이스 9 — 기록을 꺼도 시스템 토큰의 방 생성·CONNECT·채팅은 방 행 참·세션 속성 참으로 남고, Slack 생성·채팅은 0회,"
          + " yris.event 줄은 0이다 (yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md §4)")
  void marksSystemAccountWhileRecordingOff() throws Exception {
    jdbc.update(
        "UPDATE slack_notify_config"
            + " SET chat_enabled = true, room_enabled = true, join_enabled = false WHERE id = 1");
    ReflectionTestUtils.setField(slackNotifier, "switchReadAt", null);
    SLACK.clear();
    connectAttributes.sessions.clear();
    String botToken = TestTokens.systemAccess(U4);
    try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
      HttpResponse<String> created =
          withToken(
              botToken,
              "/v1/rooms",
              """
              {"title": "꺼진 서버의 봇 방", "visibility": "PUBLIC", "cowatchTitleId": 17,
               "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
              """);
      assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
      String roomId = JSON.readTree(created.body()).get("roomId").asString();

      Client bot = connectWithToken(botToken).subscribeChat(roomId);
      bot.sendText(roomId, "offbot01", "곧 다음 화로 넘어가요");
      assertThat(bot.nextChat()).isNotNull();

      assertThat(
              jdbc.queryForObject(
                  "SELECT created_by_system FROM room WHERE room_uid = ?",
                  Boolean.class,
                  roomUid(roomId)))
          .isTrue();
      assertThat(connectAttributes.sessions)
          .singleElement()
          .satisfies(
              attributes ->
                  assertThat(attributes).containsEntry(ConnectionInfo.SYSTEM_ACCOUNT, true));
      Thread.sleep(QUIET.toMillis());
      // 바탕의 /stub/reset이 앞 테스트의 방을 끝낸 알림이 섞일 수 있어 이 방의 알림만 본다.
      assertThat(drainSlack()).as("봇이 연 방의 생성·봇 채팅").noneMatch(text -> text.endsWith(roomId + "`"));
      assertThat(logs.events()).isEmpty();

      // 웹훅이 살아 있는지 — 회원 채팅은 간다.
      Client member = connect(U1).subscribeChat(R1);
      member.sendText(R1, "offmem01", "안녕");
      assertThat(member.nextChat()).isNotNull();
      assertThat(nextSlackFor(R1)).startsWith("💬 채팅 · ");
      assertThat(logs.events()).isEmpty();
    }
  }

  @Test
  @DisplayName("사전 요청은 두 헤더를 허용하고, 번호를 실은 생성·입장·접속·채팅은 정상이며 yris.event 줄은 0이다")
  void recordsNothing() throws Exception {
    try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
      HttpResponse<String> preflight =
          rest.send(
              HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/rooms"))
                  .header("Origin", "https://yris.live")
                  .header("Access-Control-Request-Method", "POST")
                  .header(
                      "Access-Control-Request-Headers",
                      "authorization,x-yris-visitor-id,x-yris-no-track")
                  .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(preflight.statusCode()).isEqualTo(200);
      assertThat(preflight.headers().firstValue("Access-Control-Allow-Headers").orElse(""))
          .contains("x-yris-visitor-id")
          .contains("x-yris-no-track");
      assertThat(preflight.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();

      HttpResponse<String> created =
          withVisitor(
              U4,
              "/v1/rooms",
              """
              {"title": "꺼진 서버", "visibility": "PUBLIC", "cowatchTitleId": 17,
               "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
              """);
      assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
      assertThat(withVisitor(U3, "/v1/rooms/" + R1 + "/join", "").statusCode()).isEqualTo(200);

      Client u1 =
          connect(U1, Map.of(), Map.of("X-Yris-Visitor-Id", VISITOR.toString())).subscribeChat(R1);
      u1.sendText(R1, "off00001", "꺼짐");
      JsonNode element = u1.nextChat();
      assertThat(element).isNotNull();
      assertThat(element.get("b").asString()).isEqualTo("꺼짐");

      Thread.sleep(QUIET.toMillis());
      assertThat(logs.events()).isEmpty();
    }
  }

  private HttpResponse<String> withToken(String accessToken, String path, String json)
      throws Exception {
    return rest.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + accessToken)
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  /** 지금까지 받은 Slack 알림 본문의 text. */
  private static List<String> drainSlack() {
    List<String> bodies = new ArrayList<>();
    SLACK.drainTo(bodies);
    return bodies.stream().map(body -> JSON.readTree(body).get("text").asString()).toList();
  }

  /** 그 방의 다음 Slack 알림 text — 다른 방의 알림은 건너뛴다. */
  private static String nextSlackFor(String roomId) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      String body = SLACK.poll(100, TimeUnit.MILLISECONDS);
      if (body != null) {
        String text = JSON.readTree(body).get("text").asString();
        if (text.endsWith(roomId + "`")) {
          return text;
        }
      }
    }
    throw new AssertionError("no slack notification for " + roomId);
  }

  private static UUID roomUid(String roomId) {
    String hex = roomId.substring(2);
    return UUID.fromString(hex.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
  }

  private static HttpServer startWebhook() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/hook",
          exchange -> {
            SLACK.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
          });
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private HttpResponse<String> withVisitor(UUID user, String path, String json) throws Exception {
    return rest.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + TestTokens.access(user))
            .header("Origin", "https://yris.live")
            .header("X-Yris-Visitor-Id", VISITOR.toString())
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }
}
