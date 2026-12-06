package com.yris.core.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class VisitorIdFilterTest {

  @Test
  @DisplayName("대문자 UUID 를 소문자 번호로 접는다")
  void normalizesToLowerCase() {
    assertThat(VisitorIdFilter.parse("3F2504E0-4F89-11D3-9A0C-0305E82C3301"))
        .hasValueSatisfying(
            id -> assertThat(id.toString()).isEqualTo("3f2504e0-4f89-11d3-9a0c-0305e82c3301"));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @NullSource
  @ValueSource(
      strings = {
        "",
        "1-2-3-4-5",
        "3f2504e0-4f89-11d3-9a0c-0305e82c330",
        "3f2504e04f8911d39a0c0305e82c3301",
        " 3f2504e0-4f89-11d3-9a0c-0305e82c3301",
        "3f2504e0-4f89-11d3-9a0c-0305e82c330g"
      })
  @DisplayName("없거나 8-4-4-4-12 16진 형식이 아니면 「없음」이다")
  void treatsMalformedAsAbsent(String raw) {
    assertThat(VisitorIdFilter.parse(raw)).isEmpty();
  }

  @Test
  @DisplayName("케이스 18 ④ — 쿠키가 있고 헤더 번호가 다를 때만 그 헤더 번호를 예전 번호 속성에 둔다")
  void exposesPreviousVisitorIdOnlyWhenCookieAndHeaderDiffer() throws Exception {
    UUID cookie = UUID.randomUUID();
    UUID header = UUID.randomUUID();

    assertThat(previousOf(cookie, header)).isEqualTo(header);
    assertThat(previousOf(cookie, cookie)).isNull();
    assertThat(previousOf(cookie, null)).isNull();
    // 쿠키가 없으면 헤더 번호가 곧 지금 번호다 — 넘길 예전 번호가 없다.
    assertThat(previousOf(null, header)).isNull();
  }

  @Test
  @DisplayName("케이스 1 — 유효한 쿠키만 있으면 출처는 COOKIE, 번호는 쿠키 값이다")
  void marksCookieSource() throws Exception {
    UUID cookie = UUID.randomUUID();

    Filtered result = filter(cookie.toString(), null);

    assertThat(result.source()).isEqualTo(VisitorIdSource.COOKIE);
    assertThat(result.visitorId()).isEqualTo(cookie);
    assertThat(result.setCookie()).isNull();
  }

  @Test
  @DisplayName("케이스 2 — 쿠키 없이 유효한 헤더면 출처는 HEADER, 번호는 소문자 헤더 값이고 쿠키를 싣는다")
  void marksHeaderSource() throws Exception {
    UUID header = UUID.randomUUID();

    Filtered result = filter(null, header.toString().toUpperCase());

    assertThat(result.source()).isEqualTo(VisitorIdSource.HEADER);
    assertThat(result.visitorId()).isEqualTo(header);
    assertThat(result.setCookie()).startsWith(VisitorCookies.NAME + "=" + header + ";");
  }

  @Test
  @DisplayName("케이스 3 — 쿠키·헤더가 없으면 출처는 NEW, 새 번호로 쿠키를 싣는다")
  void marksNewSource() throws Exception {
    Filtered result = filter(null, null);

    assertThat(result.source()).isEqualTo(VisitorIdSource.NEW);
    assertThat(result.visitorId()).isNotNull();
    assertThat(result.setCookie()).startsWith(VisitorCookies.NAME + "=" + result.visitorId());
  }

  @Test
  @DisplayName("케이스 4 — 쿠키와 다른 헤더가 오면 출처는 COOKIE, 번호는 쿠키, 헤더 번호는 예전 번호 속성이다")
  void keepsCookieOverDifferentHeader() throws Exception {
    UUID cookie = UUID.randomUUID();
    UUID header = UUID.randomUUID();

    Filtered result = filter(cookie.toString(), header.toString());

    assertThat(result.source()).isEqualTo(VisitorIdSource.COOKIE);
    assertThat(result.visitorId()).isEqualTo(cookie);
    assertThat(result.previous()).isEqualTo(header);
  }

  @Test
  @DisplayName("케이스 5 — 틀린 형식의 쿠키·헤더는 없는 것으로 보고 NEW다")
  void treatsMalformedPairAsNew() throws Exception {
    Filtered result = filter("1-2-3-4-5", "abc");

    assertThat(result.source()).isEqualTo(VisitorIdSource.NEW);
  }

  @Test
  @DisplayName("케이스 6 — 대문자 쿠키도 COOKIE이고 번호는 소문자로 접힌다")
  void foldsUpperCaseCookie() throws Exception {
    UUID cookie = UUID.randomUUID();

    Filtered result = filter(cookie.toString().toUpperCase(), null);

    assertThat(result.source()).isEqualTo(VisitorIdSource.COOKIE);
    assertThat(result.visitorId().toString()).isEqualTo(cookie.toString());
  }

  private static Filtered filter(String cookie, String header) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/anime/3/guide");
    if (cookie != null) {
      request.setCookies(new Cookie(VisitorCookies.NAME, cookie));
    }
    if (header != null) {
      request.addHeader(YrisHeaders.VISITOR_ID, header);
    }
    MockHttpServletResponse response = new MockHttpServletResponse();
    new VisitorIdFilter(false).doFilter(request, response, new MockFilterChain());
    return new Filtered(
        (UUID) request.getAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE),
        (VisitorIdSource) request.getAttribute(YrisHeaders.VISITOR_SOURCE_ATTRIBUTE),
        (UUID) request.getAttribute(YrisHeaders.PREVIOUS_VISITOR_ID_ATTRIBUTE),
        response.getHeader(HttpHeaders.SET_COOKIE));
  }

  private record Filtered(
      UUID visitorId, VisitorIdSource source, UUID previous, String setCookie) {}

  private static Object previousOf(UUID cookie, UUID header) throws Exception {
    MockHttpServletRequest request =
        new MockHttpServletRequest("GET", "/v1/visitors/guide-requests");
    if (cookie != null) {
      request.setCookies(new Cookie(VisitorCookies.NAME, cookie.toString()));
    }
    if (header != null) {
      request.addHeader(YrisHeaders.VISITOR_ID, header.toString());
    }
    new VisitorIdFilter(false)
        .doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
    return request.getAttribute(YrisHeaders.PREVIOUS_VISITOR_ID_ATTRIBUTE);
  }
}
