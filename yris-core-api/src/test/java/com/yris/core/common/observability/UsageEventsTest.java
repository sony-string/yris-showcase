package com.yris.core.common.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.yris.core.common.config.WebMvcConfig;
import com.yris.core.common.security.AccessTokenAuthenticationFilter;
import com.yris.core.common.web.VisitorIdSource;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.testsupport.CapturedUsageEvents;
import com.yris.core.testsupport.CapturedUsageEvents.Event;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** 이용 사건 기록기 — 칸 선언·형식 검사·실패 격리와 요청에서 읽는 공통 칸(방문자 번호·출처·거부·웹/확장). */
class UsageEventsTest {

  private static final String EXTENSION_ORIGIN =
      "chrome-extension://bfeeeonfknhgbggnaimejilgfcbengpn";

  private CapturedUsageEvents events;

  @BeforeEach
  void startCapture() {
    events = CapturedUsageEvents.start();
  }

  @AfterEach
  void stopCapture() {
    events.close();
    UsageEvents.output(null);
    RequestContextHolder.resetRequestAttributes();
  }

  private static UsageEvent guideView() {
    return UsageEvent.of(UsageEventType.GUIDE_VIEW)
        .with("anime_id", 3L)
        .with("season", 1)
        .with("episode", 2)
        .with("outcome", "ok");
  }

  private Event recordOne(UsageEvent event) {
    events.clear();
    UsageEvents.record(event);
    assertThat(events.all()).hasSize(1);
    return events.all().get(0);
  }

  private static MockHttpServletRequest currentRequest(String uri) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    return request;
  }

  @Nested
  @DisplayName("칸 선언과 형식")
  class Fields {

    @ParameterizedTest(name = "{0}")
    @EnumSource(UsageEventType.class)
    @DisplayName("케이스 8 — 어떤 사건도 금지 칸 이름을 선언하지 않는다")
    void declaresNoForbiddenField(UsageEventType type) {
      Set<String> overlap = new HashSet<>(type.fields().keySet());
      overlap.retainAll(UsageEventType.FORBIDDEN_FIELDS);

      assertThat(overlap).isEmpty();
    }

    @Test
    @DisplayName("공통 칸과 선언 칸을 그 순서대로 싣고, 넣지 않은 선언 칸은 null로 싣는다")
    void writesCommonThenDeclaredFields() {
      Event line = recordOne(guideView());

      assertThat(line.message()).isEqualTo("guide.view");
      assertThat(line.level()).isEqualTo("INFO");
      assertThat(line.fields().keySet())
          .containsExactly(
              "event_id",
              "action",
              "category",
              "visitor_id",
              "visitor_source",
              "logged_in",
              "client",
              "anime_id",
              "season",
              "episode",
              "outcome",
              "entry");
      assertThat(line.fields())
          .containsEntry("action", "guide")
          .containsEntry("category", "view")
          .containsEntry("anime_id", 3L)
          .containsEntry("season", 1)
          .containsEntry("entry", null);
    }

    @Test
    @DisplayName("문자 칸의 열거값은 소문자 이름으로 싣는다")
    void lowercasesEnumValues() {
      Event line =
          recordOne(UsageEvent.of(UsageEventType.LANDING_VIEW).with("lang", VisitorIdSource.NEW));

      assertThat(line.get("lang")).isEqualTo("new");
    }

    @Test
    @DisplayName("케이스 10 — 선언 밖 칸은 버리고 경고를 남기며 사건 줄은 그대로 남는다")
    void dropsUndeclaredField() {
      try (CapturedLogs warnings = CapturedLogs.of(UsageEvent.class)) {
        Event line = recordOne(guideView().with("email", "a@b"));

        assertThat(line.fields()).doesNotContainKey("email");
        assertThat(line.fields().values()).doesNotContain("a@b");
        assertThat(warnings.warnings()).hasSize(1).allSatisfy(w -> assertThat(w).contains("email"));
        assertThat(warnings.warnings().get(0)).doesNotContain("a@b");
      }
    }

    @Test
    @DisplayName("케이스 11 — 형식이 다른 값은 버리고(null로 싣고) 경고를 남긴다")
    void dropsMistypedValues() {
      try (CapturedLogs warnings = CapturedLogs.of(UsageEvent.class)) {
        Event text = recordOne(guideView().with("anime_id", "3"));
        Event map = recordOne(guideView().with("anime_id", Map.of("k", 1)));
        Event number = recordOne(UsageEvent.of(UsageEventType.LANDING_VIEW).with("lang", 1));

        assertThat(text.fields()).containsEntry("anime_id", null);
        assertThat(map.fields()).containsEntry("anime_id", null);
        assertThat(number.fields()).containsEntry("lang", null);
        assertThat(warnings.warnings()).hasSize(3);
      }
    }

    @Test
    @DisplayName("케이스 53 — 사건마다 event_id가 다르고 UUID 형식이다")
    void issuesDistinctEventIds() {
      Object first = recordOne(guideView()).get("event_id");
      Object second = recordOne(guideView()).get("event_id");

      assertThat(first).isNotEqualTo(second);
      for (Object id : new Object[] {first, second}) {
        assertThat(UUID.fromString((String) id).toString()).isEqualTo(id);
      }
    }
  }

  @Nested
  @DisplayName("켜기 설정과 실패 격리")
  class Switch {

    @Test
    @DisplayName("꺼져 있으면 한 줄도 남기지 않는다")
    void writesNothingWhenDisabled() {
      UsageEvents.configure(false, new String[] {CapturedUsageEvents.WEB_ORIGIN});

      UsageEvents.record(guideView());

      assertThat(events.all()).isEmpty();
    }

    @Test
    @DisplayName("케이스 12 — 출력이 실패해도 정상 반환하고, 값 없이 경고 한 줄만 남긴다")
    void swallowsOutputFailure() {
      UsageEvents.output(
          (message, fields) -> {
            throw new IllegalStateException("출력 실패");
          });

      try (CapturedLogs warnings = CapturedLogs.of(UsageEvents.class)) {
        assertThatCode(
                () -> UsageEvents.record(guideView().with("anime_id", 777_001L).with("entry", "x")))
            .doesNotThrowAnyException();

        assertThat(warnings.warnings())
            .singleElement()
            .satisfies(
                warning ->
                    assertThat(warning)
                        .contains("GUIDE_VIEW", IllegalStateException.class.getName())
                        .doesNotContain("777001", "출력 실패"));
      }
    }

    @Test
    @DisplayName("케이스 57 — 기동 배선이 켜기 설정과 웹 출처 목록을 정한다(* 항목은 웹 출처가 아니다)")
    void wiresFromWebMvcConfig() {
      new WebMvcConfig(
          new String[] {"http://localhost:5173", EXTENSION_ORIGIN, "https://*.x.io"}, true);

      MockHttpServletRequest request = currentRequest("/v1/anime/3/guide");
      request.addHeader(HttpHeaders.ORIGIN, "http://localhost:5173");
      assertThat(recordOne(guideView()).get("client")).isEqualTo("web");

      request = currentRequest("/v1/anime/3/guide");
      request.addHeader(HttpHeaders.ORIGIN, "https://a.x.io");
      assertThat(recordOne(guideView()).get("client")).isNull();

      new WebMvcConfig(new String[] {"http://localhost:5173"}, false);
      UsageEvents.record(guideView());
      assertThat(events.all()).hasSize(1);
    }
  }

  @Nested
  @DisplayName("요청에서 읽는 공통 칸")
  class RequestFacts {

    @Test
    @DisplayName("케이스 14 — 요청 밖 스레드에서는 번호·출처·client가 null이고 logged_in은 false다")
    void leavesRequestFieldsEmptyOutsideRequest() {
      currentRequest("/v1/anime/3/guide")
          .setAttribute(AccessTokenAuthenticationFilter.AUTHENTICATED_USER_ID, 42L);

      CompletableFuture.runAsync(() -> UsageEvents.record(guideView())).join();

      Event line = events.all().get(0);
      assertThat(line.fields())
          .containsEntry("visitor_id", null)
          .containsEntry("visitor_source", null)
          .containsEntry("client", null)
          .containsEntry("logged_in", false);
    }

    @Test
    @DisplayName("/v1 요청은 필터가 정한 번호와 출처를 싣는다")
    void usesFilterDecision() {
      UUID visitorId = UUID.randomUUID();
      MockHttpServletRequest request = currentRequest("/v1/main");
      request.setAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE, visitorId);
      request.setAttribute(YrisHeaders.VISITOR_SOURCE_ATTRIBUTE, VisitorIdSource.COOKIE);
      // 필터가 정한 값이 있으면 헤더는 보지 않는다.
      request.addHeader(YrisHeaders.VISITOR_ID, UUID.randomUUID().toString());

      Event line = recordOne(UsageEvent.of(UsageEventType.HOME_VIEW));

      assertThat(line.fields())
          .containsEntry("visitor_id", visitorId.toString())
          .containsEntry("visitor_source", "cookie");
    }

    @Test
    @DisplayName("케이스 15·16 — /auth 요청은 유효한 번호 헤더만 header로 싣고, 틀리거나 없으면 null이다")
    void readsHeaderOutsideV1() {
      UUID visitorId = UUID.randomUUID();
      currentRequest("/auth/signup")
          .addHeader(YrisHeaders.VISITOR_ID, visitorId.toString().toUpperCase());
      assertThat(recordOne(UsageEvent.of(UsageEventType.ACCOUNT_LOGOUT)).fields())
          .containsEntry("visitor_id", visitorId.toString())
          .containsEntry("visitor_source", "header");

      currentRequest("/auth/signup").addHeader(YrisHeaders.VISITOR_ID, "xyz");
      assertThat(recordOne(UsageEvent.of(UsageEventType.ACCOUNT_LOGOUT)).fields())
          .containsEntry("visitor_id", null)
          .containsEntry("visitor_source", null);

      currentRequest("/auth/signup");
      assertThat(recordOne(UsageEvent.of(UsageEventType.ACCOUNT_LOGOUT)).fields())
          .containsEntry("visitor_id", null)
          .containsEntry("visitor_source", null);
    }

    @Test
    @DisplayName("케이스 17·18 — 거부 표시가 있으면 번호 없이 opted_out으로 싣는다")
    void dropsVisitorIdWhenOptedOut() {
      MockHttpServletRequest gpc = currentRequest("/v1/anime/3/guide");
      gpc.setAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE, UUID.randomUUID());
      gpc.setAttribute(YrisHeaders.VISITOR_SOURCE_ATTRIBUTE, VisitorIdSource.COOKIE);
      gpc.addHeader("Sec-GPC", "1");
      assertThat(recordOne(guideView()).fields())
          .containsEntry("visitor_id", null)
          .containsEntry("visitor_source", "opted_out");

      MockHttpServletRequest noTrack = currentRequest("/auth/refresh");
      noTrack.addHeader(YrisHeaders.VISITOR_ID, UUID.randomUUID().toString());
      noTrack.addHeader(YrisHeaders.NO_TRACK, "1");
      assertThat(recordOne(UsageEvent.of(UsageEventType.ACCOUNT_LOGOUT)).fields())
          .containsEntry("visitor_id", null)
          .containsEntry("visitor_source", "opted_out");
    }

    @Test
    @DisplayName("케이스 58 — 서버가 새로 만든 번호는 거부 표시가 있어도 출처가 new다")
    void keepsNewSourceWhenOptedOut() {
      for (String header : new String[] {"Sec-GPC", YrisHeaders.NO_TRACK}) {
        MockHttpServletRequest request = currentRequest("/v1/anime/3/guide");
        request.setAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE, UUID.randomUUID());
        request.setAttribute(YrisHeaders.VISITOR_SOURCE_ATTRIBUTE, VisitorIdSource.NEW);
        request.addHeader(header, "1");

        assertThat(recordOne(guideView()).fields())
            .containsEntry("visitor_id", null)
            .containsEntry("visitor_source", "new");
      }
    }

    @Test
    @DisplayName("케이스 19 — 값이 1이 아닌 거부 헤더는 거부가 아니다")
    void ignoresOtherOptOutValues() {
      UUID visitorId = UUID.randomUUID();
      MockHttpServletRequest request = currentRequest("/auth/refresh");
      request.addHeader(YrisHeaders.VISITOR_ID, visitorId.toString());
      request.addHeader("Sec-GPC", "0");
      request.addHeader(YrisHeaders.NO_TRACK, "yes");

      assertThat(recordOne(UsageEvent.of(UsageEventType.ACCOUNT_LOGOUT)).fields())
          .containsEntry("visitor_id", visitorId.toString())
          .containsEntry("visitor_source", "header");
    }

    @Test
    @DisplayName("케이스 20 — Origin으로 web·extension을 가르고, 웹 출처 목록이 비면 웹도 null이다")
    void judgesClientFromOrigin() {
      assertThat(clientsFor()).containsExactly("web", "extension", null);

      UsageEvents.configure(true, new String[0]);
      assertThat(clientsFor()).containsExactly(null, "extension", null);
    }

    @Test
    @DisplayName("Origin이 없는 요청은 Sec-Fetch-Site가 none일 때만 extension이다")
    void judgesExtensionGetWithoutOrigin() {
      assertThat(clientWithoutOrigin("none")).isEqualTo("extension");
      assertThat(clientWithoutOrigin("same-site")).isNull();
      assertThat(clientWithoutOrigin("cross-site")).isNull();
      assertThat(clientWithoutOrigin(null)).isNull();
    }

    private Object clientWithoutOrigin(String secFetchSite) {
      MockHttpServletRequest request = currentRequest("/v1/anime/3/guide");
      if (secFetchSite != null) {
        request.addHeader("Sec-Fetch-Site", secFetchSite);
      }
      return recordOne(guideView()).get("client");
    }

    private Object[] clientsFor() {
      return Arrays.stream(new String[] {CapturedUsageEvents.WEB_ORIGIN, EXTENSION_ORIGIN, null})
          .map(
              origin -> {
                MockHttpServletRequest request = currentRequest("/v1/anime/3/guide");
                if (origin != null) {
                  request.addHeader(HttpHeaders.ORIGIN, origin);
                }
                return recordOne(guideView()).get("client");
              })
          .toArray();
    }

    @Test
    @DisplayName("케이스 32 — 확장의 재발급은 번호 헤더를 header로, 출처를 extension으로 싣는다")
    void recordsExtensionRefresh() {
      UUID visitorId = UUID.randomUUID();
      MockHttpServletRequest request = currentRequest("/auth/refresh");
      request.addHeader(HttpHeaders.ORIGIN, EXTENSION_ORIGIN);
      request.addHeader(YrisHeaders.VISITOR_ID, visitorId.toString());

      Event line =
          recordOne(
              UsageEvent.of(UsageEventType.ACCOUNT_SESSION_REFRESH)
                  .with("outcome", "ok")
                  .loggedIn(true));

      assertThat(line.fields())
          .containsEntry("visitor_id", visitorId.toString())
          .containsEntry("visitor_source", "header")
          .containsEntry("client", "extension");
    }

    @Test
    @DisplayName("logged_in은 인증 결과가 기본값이고, 직접 정한 값이 우선한다")
    void judgesLoggedIn() {
      currentRequest("/v1/main");
      assertThat(recordOne(UsageEvent.of(UsageEventType.HOME_VIEW)).get("logged_in"))
          .isEqualTo(false);

      currentRequest("/v1/main")
          .setAttribute(AccessTokenAuthenticationFilter.AUTHENTICATED_USER_ID, 42L);
      Event authenticated = recordOne(UsageEvent.of(UsageEventType.HOME_VIEW));
      assertThat(authenticated.get("logged_in")).isEqualTo(true);
      assertThat(authenticated.fields().values()).doesNotContain(42L);

      assertThat(
              recordOne(UsageEvent.of(UsageEventType.ACCOUNT_LOGOUT).loggedIn(false))
                  .get("logged_in"))
          .isEqualTo(false);
    }
  }
}
