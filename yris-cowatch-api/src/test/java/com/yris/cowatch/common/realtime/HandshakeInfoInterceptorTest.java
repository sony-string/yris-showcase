package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** 핸드셰이크 정보 — 접속 IP는 {@code X-Forwarded-For}의 모든 줄을 이어 읽는다. */
class HandshakeInfoInterceptorTest {

  private final HandshakeInfoInterceptor interceptor =
      new HandshakeInfoInterceptor(new String[] {"https://yris.live"});

  @Test
  @DisplayName("X-Forwarded-For가 두 줄이면 첫 줄이 아니라 이어 붙인 값의 오른쪽 공인 주소가 접속 IP다")
  void readsEveryForwardedForLine() {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ws");
    request.addHeader("X-Forwarded-For", "6.6.6.6");
    request.addHeader("X-Forwarded-For", "203.0.113.7");
    Map<String, Object> attributes = new HashMap<>();

    interceptor.beforeHandshake(
        new ServletServerHttpRequest(request),
        new ServletServerHttpResponse(new MockHttpServletResponse()),
        null,
        attributes);

    assertThat(attributes).containsEntry(ConnectionInfo.CLIENT_IP, "203.0.113.7");
  }
}
