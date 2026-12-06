package com.yris.core.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.web.VisitorCookies;
import com.yris.core.support.AuthIntegrationTestSupport;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 방문자 번호 필터 — 번호를 정하는 순서와 응답에 싣는 것 (SPEC-FDH-12-core-api 케이스 8 · 10 ~ 13 · 15).
 *
 * <p>가이드 요청이 그 번호를 쓰는지(케이스 9 · 14 · 16 · 17)는 {@code GuideRequestIntegrationTest}가 본다.
 */
class VisitorIdFilterIntegrationTest extends AuthIntegrationTestSupport {

  private static final String VISITOR_HEADER = "X-Yris-Visitor-Id";
  private static final String PUBLIC_GET = "/v1/visitors/inquiry-categories?lang=ko";

  @Autowired private StringRedisTemplate redisTemplate;

  @BeforeEach
  void clearBuckets() {
    Set<String> buckets = redisTemplate.keys("rl:*");
    if (!buckets.isEmpty()) {
      redisTemplate.delete(buckets);
    }
  }

  @Test
  @DisplayName("케이스 8 — 첫 요청이면 비회원·회원 모두 새 번호를 응답 헤더와 쿠키로 받는다")
  void issuesNewIdOnFirstRequest() {
    String token = authenticate(registeredSession()).accessToken();
    List<MvcTestResult> results =
        List.of(
            mvc.get().uri(PUBLIC_GET).exchange(),
            mvc.get()
                .uri("/v1/guide-requests")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange());

    for (MvcTestResult result : results) {
      String visitorId = visitorHeader(result);
      assertThat(visitorId).matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
      assertThat(setCookie(result))
          .startsWith(VisitorCookies.NAME + "=" + visitorId + ";")
          .contains("Path=/v1", "HttpOnly", "SameSite=Lax", "Max-Age=34560000")
          .doesNotContain("Domain");
    }
    assertThat(visitorHeader(results.get(0))).isNotEqualTo(visitorHeader(results.get(1)));
  }

  @Test
  @DisplayName("케이스 9 — 유효한 쿠키가 있으면 헤더보다 쿠키이고, 쿠키를 다시 싣지 않는다")
  void prefersCookieAndDoesNotReissue() {
    UUID cookie = UUID.randomUUID();

    for (String header : new String[] {null, UUID.randomUUID().toString()}) {
      MockMvcRequestBuilder request =
          mvc.get().uri(PUBLIC_GET).cookie(new Cookie(VisitorCookies.NAME, cookie.toString()));
      if (header != null) {
        request = request.header(VISITOR_HEADER, header);
      }
      MvcTestResult result = request.exchange();

      assertThat(visitorHeader(result)).isEqualTo(cookie.toString());
      assertThat(setCookie(result)).isNull();
    }
  }

  @Test
  @DisplayName("케이스 10 — 쿠키가 없으면 헤더 번호로 복원하고 그 값으로 쿠키를 싣는다")
  void restoresFromHeader() {
    String header = UUID.randomUUID().toString();

    MvcTestResult result = mvc.get().uri(PUBLIC_GET).header(VISITOR_HEADER, header).exchange();

    assertThat(visitorHeader(result)).isEqualTo(header);
    assertThat(setCookie(result)).startsWith(VisitorCookies.NAME + "=" + header + ";");
  }

  @Test
  @DisplayName("케이스 11 — 형식이 틀린 쿠키·헤더는 없는 것으로 보고, 대문자 번호는 소문자로 접는다")
  void ignoresMalformedAndLowercases() {
    MvcTestResult malformed =
        mvc.get()
            .uri(PUBLIC_GET)
            .cookie(new Cookie(VisitorCookies.NAME, "abc"))
            .header(VISITOR_HEADER, "1-2-3-4-5")
            .exchange();

    assertThat(malformed).hasStatusOk();
    assertThat(visitorHeader(malformed))
        .isNotEqualTo("abc")
        .isNotEqualTo("00000001-0002-0003-0004-000000000005");
    assertThat(setCookie(malformed))
        .startsWith(VisitorCookies.NAME + "=" + visitorHeader(malformed));

    UUID upper = UUID.randomUUID();
    MvcTestResult upperCase =
        mvc.get().uri(PUBLIC_GET).header(VISITOR_HEADER, upper.toString().toUpperCase()).exchange();

    assertThat(visitorHeader(upperCase)).isEqualTo(upper.toString());
  }

  @Test
  @DisplayName("케이스 12 — 레이트리밋 429 · 404 · 401 응답에도 번호와 쿠키가 실린다")
  void carriesIdOnErrorResponses() {
    for (int attempt = 0; attempt < 20; attempt++) {
      visitorPutFrom("203.0.113.77");
    }
    List<MvcTestResult> results =
        List.of(
            visitorPutFrom("203.0.113.77"),
            mvc.get().uri("/v1/no-such-endpoint").exchange(),
            mvc.get().uri("/v1/guide-requests").exchange());

    assertThat(results.stream().map(result -> result.getResponse().getStatus()))
        .containsExactly(429, 404, 401);
    for (MvcTestResult result : results) {
      assertThat(visitorHeader(result)).isNotNull();
      assertThat(setCookie(result)).startsWith(VisitorCookies.NAME + "=" + visitorHeader(result));
    }
  }

  @Test
  @DisplayName("케이스 13 — /v1 밖 경로에는 번호도 쿠키도 싣지 않는다")
  void skipsOutsideV1() {
    MvcTestResult result = refresh(null);

    assertThat(visitorHeader(result)).isNull();
    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .noneMatch(value -> value.startsWith(VisitorCookies.NAME + "="));
  }

  @Test
  @DisplayName("케이스 15 — 교차 출처 응답이 방문자 번호 헤더를 노출한다")
  void exposesVisitorHeaderToCrossOrigin() {
    MvcTestResult result =
        mvc.get().uri(PUBLIC_GET).header(HttpHeaders.ORIGIN, WEB_BASE_URL).exchange();

    assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS))
        .containsIgnoringCase(VISITOR_HEADER);
  }

  private MvcTestResult visitorPutFrom(String ip) {
    return mvc.put()
        .uri("/v1/visitors/guide-requests/{id}", Long.MAX_VALUE)
        .header(VISITOR_HEADER, UUID.randomUUID().toString())
        .header("X-Forwarded-For", ip)
        .exchange();
  }

  private String visitorHeader(MvcTestResult result) {
    return result.getResponse().getHeader(VISITOR_HEADER);
  }

  /** 방문자 쿠키의 {@code Set-Cookie} 원문 — 없으면 null. */
  private String setCookie(MvcTestResult result) {
    return result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
        .filter(value -> value.startsWith(VisitorCookies.NAME + "="))
        .findFirst()
        .orElse(null);
  }
}
