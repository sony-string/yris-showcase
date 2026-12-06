package com.yris.cowatch.common.usage;

import com.yris.cowatch.common.security.AccessTokenAuthenticationFilter;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * {@link UsageContext} 인자를 요청 헤더로 채운다 — 방문자 번호 {@code X-Yris-Visitor-Id}, 기록 거부 {@code
 * Sec-GPC}·{@code X-Yris-No-Track}, 출처 {@code Origin}. 시스템 계정·비회원 표시는 인증 필터가 심은 요청 속성에서 읽고, 속성이
 * 없으면(토큰 없음·검증 실패) 거짓이다.
 *
 * <p>값이 틀리거나 없어도 오류를 내지 않는다. 쿼리 문자열·본문은 보지 않는다 — 이 해석기가 없으면 스프링이 같은 이름의 쿼리 파라미터로 레코드를 묶는다.
 */
public class UsageContextArgumentResolver implements HandlerMethodArgumentResolver {

  private final UsageClients clients;

  public UsageContextArgumentResolver(UsageClients clients) {
    this.clients = clients;
  }

  @Override
  public boolean supportsParameter(MethodParameter parameter) {
    return parameter.getParameterType() == UsageContext.class;
  }

  @Override
  public Object resolveArgument(
      MethodParameter parameter,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest,
      WebDataBinderFactory binderFactory) {
    boolean optedOut =
        NoTrack.optedOut(
            webRequest.getHeader(NoTrack.GPC_HEADER), webRequest.getHeader(NoTrack.HEADER));
    return new UsageContext(
        optedOut ? null : VisitorIds.parse(webRequest.getHeader(VisitorIds.HEADER)).orElse(null),
        optedOut,
        clients.classify(
            webRequest.getHeader(HttpHeaders.ORIGIN),
            webRequest.getHeader(UsageClients.SEC_FETCH_SITE_HEADER)),
        Boolean.TRUE.equals(
            webRequest.getAttribute(
                AccessTokenAuthenticationFilter.AUTHENTICATED_SYSTEM_ACCOUNT,
                RequestAttributes.SCOPE_REQUEST)),
        webRequest.getAttribute(
                AccessTokenAuthenticationFilter.AUTHENTICATED_GUEST,
                RequestAttributes.SCOPE_REQUEST)
            != null);
  }
}
