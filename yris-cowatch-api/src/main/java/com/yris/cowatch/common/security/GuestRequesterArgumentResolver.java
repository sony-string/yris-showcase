package com.yris.cowatch.common.security;

import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.realtime.ClientIps;
import com.yris.cowatch.common.realtime.HandshakeInfoInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * {@link GuestRequester} 인자를 채운다 — 인증 필터가 비회원 이름을 심은 요청에만 값이 있고, 그 밖에는 null이다.
 *
 * <p>IP는 실시간 연결 핸드셰이크와 같은 규칙({@link ClientIps})으로 읽는다 — {@code X-Forwarded-For}는 모든 줄을 이어서 읽는다. 같은
 * 비회원의 입장 기록과 연결 기록이 같은 주소로 남아야 거슬러 찾을 수 있다.
 */
public class GuestRequesterArgumentResolver implements HandlerMethodArgumentResolver {

  private static final String FORWARDED_FOR = "X-Forwarded-For";

  @Override
  public boolean supportsParameter(MethodParameter parameter) {
    return parameter.getParameterType() == GuestRequester.class;
  }

  @Override
  public Object resolveArgument(
      MethodParameter parameter,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest,
      WebDataBinderFactory binderFactory) {
    if (!(webRequest.getAttribute(
            AccessTokenAuthenticationFilter.AUTHENTICATED_GUEST, RequestAttributes.SCOPE_REQUEST)
        instanceof DisplayName name)) {
      return null;
    }
    HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
    String remoteAddress = request == null ? null : request.getRemoteAddr();
    String userAgent = webRequest.getHeader(HttpHeaders.USER_AGENT);
    String[] forwardedFor = webRequest.getHeaderValues(FORWARDED_FOR);
    return new GuestRequester(
        name,
        ClientIps.resolve(forwardedFor == null ? null : List.of(forwardedFor), remoteAddress),
        userAgent == null || userAgent.length() <= HandshakeInfoInterceptor.USER_AGENT_MAX
            ? userAgent
            : userAgent.substring(0, HandshakeInfoInterceptor.USER_AGENT_MAX));
  }
}
