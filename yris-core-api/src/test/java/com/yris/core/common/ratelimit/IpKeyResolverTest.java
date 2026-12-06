package com.yris.core.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * 어느 주소를 한 사람으로 세는가.
 *
 * <p>헤더를 왼쪽부터 읽으면 클라이언트가 직접 넣은 값이 키가 되어 한도가 무력화된다 — 오른쪽 끝이 우리 인프라가 붙인 값이라는 사실이 이 해석의 전제다.
 */
class IpKeyResolverTest {

  private static final String FORWARDED_FOR = "X-Forwarded-For";

  private final IpKeyResolver resolver = new IpKeyResolver();

  @Test
  @DisplayName("오른쪽부터 사설·루프백을 건너뛴 첫 공인 주소를 쓴다")
  void skipsPrivateHopsFromTheRight() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(FORWARDED_FOR, "1.1.1.1, 203.0.113.7, 10.0.1.5");
    request.setRemoteAddr("10.0.2.9");

    assertThat(resolver.resolve(request)).contains("203.0.113.7");
  }

  @Test
  @DisplayName("헤더가 없으면 요청의 직전 주소를 쓴다")
  void fallsBackToRemoteAddress() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRemoteAddr("198.51.100.4");

    assertThat(resolver.resolve(request)).contains("198.51.100.4");
  }

  @Test
  @DisplayName("헤더가 전부 사설 주소면 직전 주소로 내려간다")
  void fallsBackWhenEveryHopIsPrivate() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(FORWARDED_FOR, "10.0.0.1, 192.168.0.2, 127.0.0.1");
    request.setRemoteAddr("10.0.2.9");

    assertThat(resolver.resolve(request)).contains("10.0.2.9");
  }

  @Test
  @DisplayName("주소 모양이 아닌 값은 건너뛴다")
  void ignoresNonAddressHops() {
    // 이름을 그대로 해석하면 위조된 헤더 하나가 서버에 DNS 조회를 시킨다.
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(FORWARDED_FOR, "203.0.113.7, evil.example.com");
    request.setRemoteAddr("10.0.2.9");

    assertThat(resolver.resolve(request)).contains("203.0.113.7");
  }

  @Test
  @DisplayName("헤더가 두 줄이면 첫 줄이 아니라 모든 줄을 이은 값의 오른쪽부터 읽는다")
  void readsEveryHeaderLine() {
    // 첫 줄은 보낸 쪽이 고른 값이다 — 그 값이 키가 되면 한도를 줄마다 새로 받는다.
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(FORWARDED_FOR, "6.6.6.6");
    request.addHeader(FORWARDED_FOR, "203.0.113.7, 10.0.1.5");
    request.setRemoteAddr("10.0.2.9");

    assertThat(resolver.resolve(request)).contains("203.0.113.7");
  }
}
