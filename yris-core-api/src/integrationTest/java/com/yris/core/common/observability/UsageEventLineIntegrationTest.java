package com.yris.core.common.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.web.VisitorCookies;
import com.yris.core.support.GuideIntegrationTestSupport;
import com.yris.core.testsupport.CapturedUsageEvents;
import jakarta.servlet.http.Cookie;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 이용 사건 줄의 실제 모양 — 앱 로그 설정 그대로 콘솔에 나간 한 줄 JSON을 붙잡아 칸 이름·형식·가림 무영향·금지 값 부재를 본다. 실패 격리와 켜기 설정도 요청
 * 단위로 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
class UsageEventLineIntegrationTest extends GuideIntegrationTestSupport {

  private static final ObjectMapper JSON = new ObjectMapper();

  /** 로그 설정이 붙이는 칸 — 사건 칸이 아니다. */
  private static final Set<String> LOG_FIELDS =
      Set.of(
          "timestamp",
          "@version",
          "message",
          "logger",
          "thread_name",
          "level",
          "level_value",
          "service",
          "traceId",
          "tags");

  private static final Set<String> COMMON_FIELDS =
      Set.of(
          "event_id", "action", "category", "visitor_id", "visitor_source", "logged_in", "client");

  private CapturedUsageEvents events;

  @BeforeEach
  void startCapture() {
    events = CapturedUsageEvents.start();
  }

  @AfterEach
  void stopCapture() {
    events.close();
    UsageEvents.output(null);
  }

  private static List<JsonNode> eventLines(CapturedOutput output) {
    return output
        .getOut()
        .lines()
        .filter(line -> line.startsWith("{") && line.contains("\"yris.event\""))
        .map(JSON::readTree)
        .filter(node -> "yris.event".equals(node.path("logger").asString(null)))
        .toList();
  }

  private MvcTestResult guideWithCookie(UUID cookie) {
    return mvc.get()
        .uri("/v1/anime/{animeId}/guide", frieren)
        .param("season", "1")
        .param("episode", "3")
        .param("lang", "ko")
        .cookie(new Cookie(VisitorCookies.NAME, cookie.toString()))
        .exchange();
  }

  @Test
  @DisplayName("케이스 7·54 — 공통 칸이 맨 위 필드로 모두 있고, 없는 값은 JSON null, 숫자·참거짓은 그 형식이며 가려지지 않는다")
  void writesTopLevelTypedFields(CapturedOutput output) {
    views.putMeta(frieren, 3);
    views.putSimpleBlock(frieren, "ko", 3, "episode-summary");
    UUID cookie = UUID.randomUUID();

    assertThat(guideWithCookie(cookie)).hasStatusOk();

    JsonNode line = eventLines(output).getFirst();
    assertThat(line.get("logger").asString()).isEqualTo("yris.event");
    assertThat(line.get("message").asString()).isEqualTo("guide.view");
    assertThat(line.get("level").asString()).isEqualTo("INFO");
    assertThat(line.get("service").asString()).isEqualTo("yris-core-api");
    assertThat(UUID.fromString(line.get("event_id").asString())).isNotNull();
    assertThat(line.get("action").asString()).isEqualTo("guide");
    assertThat(line.get("category").asString()).isEqualTo("view");
    assertThat(line.get("visitor_id").asString()).isEqualTo(cookie.toString());
    assertThat(line.get("visitor_source").asString()).isEqualTo("cookie");
    assertThat(line.get("logged_in").isBoolean()).isTrue();
    assertThat(line.get("logged_in").asBoolean()).isFalse();
    assertThat(line.has("client")).isTrue();
    assertThat(line.get("client").isNull()).isTrue();
    assertThat(line.get("anime_id").isNumber()).isTrue();
    assertThat(line.get("anime_id").asLong()).isEqualTo(frieren);
    assertThat(line.get("season").isNumber()).isTrue();
    assertThat(line.get("episode").asInt()).isEqualTo(3);
    assertThat(line.get("outcome").asString()).isEqualTo("ok");
    assertThat(line.has("entry")).isTrue();
    assertThat(line.get("entry").isNull()).isTrue();
  }

  @Test
  @DisplayName("케이스 9 — 회원·쿠키·UA·IP·검색어가 실린 요청의 사건 줄에 그 값과 그 밖의 칸이 없다")
  void carriesNoForbiddenValues(CapturedOutput output) {
    String userAgent = "Mozilla/5.0 UsageEventProbe/9";
    String forwardedFor = "198.51.100.9";
    String uid = data.uidOf(userId).toString();

    MvcTestResult result =
        mvc.get()
            .uri("/v1/anime")
            .param("lang", "ko")
            .param("q", "진격")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
            .header(HttpHeaders.USER_AGENT, userAgent)
            .header("X-Forwarded-For", forwardedFor)
            .cookie(new Cookie(VisitorCookies.NAME, UUID.randomUUID().toString()))
            .exchange();

    assertThat(result).hasStatusOk();
    List<JsonNode> lines = eventLines(output);
    assertThat(lines).hasSize(1);
    JsonNode line = lines.getFirst();
    Set<String> allowed = new HashSet<>(LOG_FIELDS);
    allowed.addAll(COMMON_FIELDS);
    allowed.addAll(UsageEventType.ANIME_LIST_SEARCH.fields().keySet());
    assertThat(line.propertyNames())
        .allSatisfy(name -> assertThat(allowed.contains(name) || name.startsWith("dd.")).isTrue());
    assertThat(line.get("logged_in").asBoolean()).isTrue();
    String raw = line.toString();
    assertThat(raw)
        .doesNotContain(uid, userAgent, forwardedFor, "진격", session.accessToken())
        .doesNotContain("\"userId\"", "\"uid\"", "\"user_id\"");
  }

  @Test
  @DisplayName("케이스 13 — 기록 출력이 실패해도 가이드 조회는 200이고 본문이 같다")
  void keepsResponseWhenRecordingFails() {
    views.putMeta(frieren, 3);
    views.putSimpleBlock(frieren, "ko", 3, "episode-summary");
    UUID cookie = UUID.randomUUID();
    String expected = bodyOf(guideWithCookie(cookie));

    UsageEvents.output(
        (message, fields) -> {
          throw new IllegalStateException("출력 실패");
        });
    MvcTestResult failing = guideWithCookie(cookie);

    assertThat(failing).hasStatusOk();
    assertThat(bodyOf(failing)).isEqualTo(expected);
  }

  @Test
  @DisplayName("케이스 21 — 허용 밖 출처의 가이드 요청은 403이고 사건이 없다")
  void recordsNothingForDisallowedOrigin() {
    views.putMeta(frieren, 3);

    MvcTestResult result =
        mvc.get()
            .uri("/v1/anime/{animeId}/guide", frieren)
            .param("season", "1")
            .param("episode", "3")
            .param("lang", "ko")
            .header(HttpHeaders.ORIGIN, "https://evil.example")
            .exchange();

    assertThat(result).hasStatus(403);
    assertThat(events.all()).isEmpty();
  }

  @Test
  @DisplayName("케이스 46 — 가이드·회차 목록·작품 목록 사전 요청이 세 헤더를 허용한다")
  void allowsNewHeadersOnPreflight() {
    for (MvcTestResult result : preflights()) {
      assertThat(result).hasStatusOk();
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS))
          .containsIgnoringCase("x-yris-entry")
          .containsIgnoringCase("x-yris-open-from")
          .containsIgnoringCase("x-yris-no-track");
    }
  }

  @Test
  @DisplayName("케이스 56 — 기록이 꺼져 있으면 사건 줄이 0이고 응답·쿠키·사전 요청 허용은 켜졌을 때와 같다")
  void writesNothingWhenDisabled() {
    views.putMeta(frieren, 3);
    views.putSimpleBlock(frieren, "ko", 3, "episode-summary");
    UUID cookie = UUID.randomUUID();
    MvcTestResult enabledGuide = guideWithCookie(cookie);
    MvcTestResult enabledFirstVisit = firstVisitGuide();
    events.close();

    try (CapturedUsageEvents disabled = CapturedUsageEvents.startDisabled()) {
      MvcTestResult guide = guideWithCookie(cookie);
      MvcTestResult firstVisit = firstVisitGuide();
      MvcTestResult refreshed = refresh(session.refreshToken());
      List<MvcTestResult> preflights = preflights();

      assertThat(disabled.all()).isEmpty();
      assertThat(guide).hasStatusOk();
      assertThat(bodyOf(guide)).isEqualTo(bodyOf(enabledGuide));
      assertThat(firstVisit.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
          .anySatisfy(value -> assertThat(value).startsWith(VisitorCookies.NAME + "="));
      assertThat(enabledFirstVisit.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
          .anySatisfy(value -> assertThat(value).startsWith(VisitorCookies.NAME + "="));
      assertThat(refreshed).hasStatusOk();
      assertThat(preflights).allSatisfy(result -> assertThat(result).hasStatusOk());
    } finally {
      events = CapturedUsageEvents.start();
    }
  }

  private MvcTestResult firstVisitGuide() {
    return mvc.get()
        .uri("/v1/anime/{animeId}/guide", frieren)
        .param("season", "1")
        .param("episode", "3")
        .param("lang", "ko")
        .exchange();
  }

  private List<MvcTestResult> preflights() {
    return List.of(
            "/v1/anime/" + frieren + "/guide", "/v1/anime/" + frieren + "/episodes", "/v1/anime")
        .stream()
        .map(
            path ->
                mvc.options()
                    .uri(path)
                    .header(HttpHeaders.ORIGIN, CapturedUsageEvents.WEB_ORIGIN)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                    .header(
                        HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                        "x-yris-entry, x-yris-open-from, x-yris-no-track")
                    .exchange())
        .toList();
  }
}
