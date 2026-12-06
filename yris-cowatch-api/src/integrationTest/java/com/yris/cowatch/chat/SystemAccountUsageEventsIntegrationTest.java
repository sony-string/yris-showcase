package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * 이용 사건 네 줄의 사건별 칸 {@code system_account} — 실제 방 생성·입장·접속·채팅 경로에서 사건을 낸 계정이 시스템 계정(봇)인지 싣는다. 표시 이름의
 * {@code FDH-336 케이스 n}은 {@code yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md}
 * §4 케이스 표 번호다.
 *
 * <p>칸 값은 방이 아니라 계정 기준이다 — 회원이 연 방(「11의 방」)에 시스템 계정이 들어와도 참이다. JSON 불리언 모양은 {@code
 * UsageEventRecorderTest}가 실제 구조화 로그 인코더로 본다.
 */
class SystemAccountUsageEventsIntegrationTest extends ChatIntegrationTestSupport {

  private static final String ROOM_BODY =
      """
      {"title": %s, "visibility": "PUBLIC", "cowatchTitleId": 17,
       "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
      """;

  private final HttpClient rest = HttpClient.newHttpClient();

  @ParameterizedTest(name = "시스템 토큰={0}")
  @ValueSource(booleans = {true, false})
  @DisplayName(
      "FDH-336 케이스 40·41 — 시스템 토큰이면 방 생성·11의 방 입장·CONNECT·채팅 네 줄 모두 system_account가 참, 회원 토큰이면"
          + " 모두 거짓이다")
  void carriesSystemAccountOnFourEvents(boolean system) throws Exception {
    String memberRoom = createRoom(TestTokens.access(U3), "11의 방");
    String token = system ? TestTokens.systemAccess(U4) : TestTokens.access(U4);

    try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
      createRoom(token, system ? "10의 방" : "회원 방");
      HttpResponse<String> joined = post(token, "/v1/rooms/" + memberRoom + "/join", "");
      assertThat(joined.statusCode()).as(joined.body()).isEqualTo(200);
      Client client = connectWithToken(token).subscribeChat(memberRoom);
      client.sendText(memberRoom, "sysuse01", "안녕");
      // 회원의 새 참여는 입장 알림이 따로 방송돼 구독 뒤에 먼저 닿을 수 있다 — 자기 채팅이 닿을 때까지 기다린다(채팅 사건은 방송 전에 남는다).
      assertThat(ownChat(client, "sysuse01")).isNotNull();

      List<CapturedLogs.Event> lines = logs.events();
      assertThat(lines)
          .extracting(CapturedLogs.Event::message)
          .containsExactlyInAnyOrder(
              "cowatch.room_create", "cowatch.room_join", "cowatch.connect", "cowatch.chat_send");
      for (CapturedLogs.Event line : lines) {
        Map<String, Object> values = line.keyValues();
        assertThat(values.get("system_account"))
            .as(line.message())
            .isInstanceOf(Boolean.class)
            .isEqualTo(system);
      }
    }
  }

  /** 요청 ID가 같은 자기 채팅 원소 — 그 앞에 온 입장 알림은 건너뛴다. 5초 안에 오지 않으면 null. */
  private static JsonNode ownChat(Client client, String requestId) throws InterruptedException {
    for (int i = 0; i < 3; i++) {
      JsonNode element = client.nextChat();
      if (element == null) {
        return null;
      }
      JsonNode request = element.get("c");
      if (request != null && requestId.equals(request.asString())) {
        return element;
      }
    }
    return null;
  }

  private String createRoom(String accessToken, String title) throws Exception {
    HttpResponse<String> created =
        post(accessToken, "/v1/rooms", ROOM_BODY.formatted(JSON.writeValueAsString(title)));
    assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
    return JSON.readTree(created.body()).get("roomId").asString();
  }

  private HttpResponse<String> post(String accessToken, String path, String json) throws Exception {
    return rest.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + accessToken)
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }
}
