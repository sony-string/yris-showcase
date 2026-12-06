package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.room.service.RoomLifecycle;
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
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 같이보기 Slack 알림(FDH-300) — 실제 채팅 저장·방 생성·참여·종료 경로에서 웹훅 본문까지. 웹훅은 로컬 HTTP 서버가 받는다.
 *
 * <p>채팅 테스트 바탕(대체 구현 프로파일)에 얹는다. 방 사건도 같은 컨텍스트에서 보려고 한 클래스에 둔다 — 웹훅 URL을 덮는 컨텍스트를 더 늘리지 않는다.
 *
 * <p>바탕의 {@code /stub/reset}은 앞 테스트가 남긴 방을 끝내며 종료 사건을 낸다. 그 알림이 스위치를 켜기 전에 꺼진 값을 읽어 1분 동안 기억할 수 있어
 * 스위치를 켠 뒤 기억을 비우고, 그 알림이 켠 뒤에 도착할 수도 있어 받은 본문은 기다리는 알림의 머리말·방으로 골라 본다.
 */
class SlackNotifyIntegrationTest extends ChatIntegrationTestSupport {

  private static final BlockingQueue<String> RECEIVED = new LinkedBlockingQueue<>();
  private static final HttpServer WEBHOOK = startWebhook();

  private final HttpClient rest = HttpClient.newHttpClient();

  @Autowired SlackNotifier slackNotifier;
  @Autowired RoomLifecycle lifecycle;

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

  @BeforeEach
  void switchesOn() {
    RECEIVED.clear();
    jdbc.update(
        "UPDATE slack_notify_config"
            + " SET chat_enabled = true, room_enabled = true, join_enabled = true WHERE id = 1");
    ReflectionTestUtils.setField(slackNotifier, "switchReadAt", null);
  }

  @AfterEach
  void switchesOff() {
    jdbc.update(
        "UPDATE slack_notify_config"
            + " SET chat_enabled = false, room_enabled = false, join_enabled = false WHERE id = 1");
  }

  @Test
  @DisplayName("케이스 13 — 켜 두면 새 메시지마다 방제·작품·회차·roomId 한 줄이 가고, 재전송은 다시 가지 않는다")
  void notifiesOncePerStoredMessage() throws Exception {
    Client u1 = connect(U1).subscribeChat(R1);

    u1.sendText(R1, "slack001", "안녕");
    u1.nextChat();

    // 회차는 고정 방이 되살아날 때 로비 요약에 담긴 지금 회차다.
    EpisodeRef now = roomRedis.findSummary(R1).orElseThrow().nowEpisode();
    assertThat(nextText("💬 채팅 · ", R1))
        .isEqualTo(
            "💬 채팅 · 진격거 2기 정주행 · 진격의 거인 %d기 %d화 · `%s`".formatted(now.season(), now.episode(), R1))
        .doesNotContain("안녕");

    u1.sendText(R1, "slack001", "안녕");
    u1.nextChat();

    assertNoMore("💬 채팅 · ", R1);
  }

  @Test
  @DisplayName("케이스 29 — 방을 만들면 생성 1회, 새 참여는 1회(다시 들어오면 0회), 방을 끝내면 종료 1회가 간다")
  void notifiesRoomCreatedJoinedEnded() throws Exception {
    HttpResponse<String> created =
        authorizedPost(
            U4,
            "/v1/rooms",
            """
            {"title": "슬랙 알림 방", "visibility": "PUBLIC", "cowatchTitleId": 17,
             "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
            """);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
    String roomId = JSON.readTree(created.body()).get("roomId").asString();

    assertThat(nextText("🆕 방 생성 · ", roomId))
        .isEqualTo("🆕 방 생성 · 슬랙 알림 방 · 진격의 거인 2기 1화 · 공개 · `%s`".formatted(roomId));

    assertThat(authorizedPost(U3, "/v1/rooms/" + roomId + "/join", "").statusCode()).isEqualTo(200);
    assertThat(nextText("👋 방 참여 · ", roomId))
        .startsWith("👋 방 참여 · 슬랙 알림 방 · 진격의 거인 2기 1화 · 접속 ")
        .endsWith("명 · `%s`".formatted(roomId))
        .doesNotContain(U3.toString());

    assertThat(authorizedPost(U3, "/v1/rooms/" + roomId + "/join", "").statusCode()).isEqualTo(200);
    assertNoMore("👋 방 참여 · ", roomId);

    assertThat(
            post("/stub/rooms/" + roomId + "/end", "{\"reason\":\"EMPTY_TIMEOUT\"}").statusCode())
        .isEqualTo(200);
    assertThat(nextText("🔚 방 종료 · ", roomId))
        .isEqualTo("🔚 방 종료 · 슬랙 알림 방 · 진격의 거인 · 빈 방 · `%s`".formatted(roomId));
  }

  @Test
  @DisplayName(
      "FDH-336 케이스 26 — 시스템 토큰으로 연 방의 생성·봇 채팅·종료는 가지 않고, 회원이 그 방에 들어오고 채팅한 것은 각 1회 간다"
          + " (yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md §4)")
  void skipsWhatBotDid() throws Exception {
    String botToken = TestTokens.systemAccess(U4);
    HttpResponse<String> created =
        authorizedPost(
            botToken,
            "/v1/rooms",
            """
            {"title": "시계 봇 방", "visibility": "PUBLIC", "cowatchTitleId": 17,
             "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
            """);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
    String roomId = JSON.readTree(created.body()).get("roomId").asString();
    assertNoMore("🆕 방 생성 · ", roomId);

    Client bot = connectWithToken(botToken).subscribeChat(roomId);
    bot.sendText(roomId, "botwait1", "곧 다음 화로 넘어가요");
    bot.nextChat();
    assertNoMore("💬 채팅 · ", roomId);

    assertThat(authorizedPost(U3, "/v1/rooms/" + roomId + "/join", "").statusCode()).isEqualTo(200);
    assertThat(nextText("👋 방 참여 · ", roomId)).startsWith("👋 방 참여 · 시계 봇 방 · ");
    assertNoMore("👋 방 참여 · ", roomId);

    Client person = connect(U3).subscribeChat(roomId);
    person.sendText(roomId, "person01", "안녕");
    person.nextChat();
    assertThat(nextText("💬 채팅 · ", roomId)).startsWith("💬 채팅 · 시계 봇 방 · ");
    assertNoMore("💬 채팅 · ", roomId);

    assertThat(lifecycle.end(roomId, "EPISODE_COMPLETED")).isTrue();
    assertNoMore("🔚 방 종료 · ", roomId);
  }

  @Test
  @DisplayName("이용 사건 기록이 켜져 있어도 방 생성 1·새 메시지 1에 알림은 각 1회이고 사건 줄도 각 1이다")
  void keepsNotificationsBesideUsageEvents() throws Exception {
    try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
      HttpResponse<String> created =
          authorizedPost(
              U4,
              "/v1/rooms",
              """
              {"title": "사건 줄 방", "visibility": "PUBLIC", "cowatchTitleId": 17,
               "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
              """);
      assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
      String roomId = JSON.readTree(created.body()).get("roomId").asString();
      assertThat(nextText("🆕 방 생성 · ", roomId)).contains("사건 줄 방");
      assertNoMore("🆕 방 생성 · ", roomId);

      Client u1 = connect(U1).subscribeChat(R1);
      u1.sendText(R1, "slackev1", "안녕");
      u1.nextChat();
      assertThat(nextText("💬 채팅 · ", R1)).doesNotContain("안녕");
      assertNoMore("💬 채팅 · ", R1);

      assertThat(logs.events())
          .extracting(CapturedLogs.Event::message)
          .containsOnlyOnce("cowatch.room_create", "cowatch.chat_send");
    }
  }

  /** 머리말과 방이 맞는 다음 알림 — 다른 알림(앞 테스트가 남긴 방의 종료 등)은 건너뛴다. */
  private String nextText(String prefix, String roomId) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (System.nanoTime() < deadline) {
      String body = RECEIVED.poll(100, TimeUnit.MILLISECONDS);
      if (body != null && matches(body, prefix, roomId)) {
        return JSON.readTree(body).get("text").asString();
      }
    }
    throw new AssertionError("no slack notification starting with " + prefix + " for " + roomId);
  }

  /** 머리말과 방이 맞는 알림이 더 오지 않는다. */
  private void assertNoMore(String prefix, String roomId) throws Exception {
    long deadline = System.nanoTime() + QUIET.toNanos();
    while (System.nanoTime() < deadline) {
      String body = RECEIVED.poll(100, TimeUnit.MILLISECONDS);
      assertThat(body != null && matches(body, prefix, roomId)).as(String.valueOf(body)).isFalse();
    }
  }

  private static boolean matches(String body, String prefix, String roomId) {
    String text = JSON.readTree(body).get("text").asString();
    return text.startsWith(prefix) && text.endsWith("`" + roomId + "`");
  }

  private HttpResponse<String> authorizedPost(UUID user, String path, String json)
      throws Exception {
    return authorizedPost(TestTokens.access(user), path, json);
  }

  private HttpResponse<String> authorizedPost(String accessToken, String path, String json)
      throws Exception {
    return rest.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + accessToken)
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private static HttpServer startWebhook() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/hook",
          exchange -> {
            RECEIVED.add(
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
          });
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
