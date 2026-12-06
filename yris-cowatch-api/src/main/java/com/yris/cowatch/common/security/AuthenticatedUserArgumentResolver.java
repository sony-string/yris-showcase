package com.yris.cowatch.common.security;

import com.yris.cowatch.common.exception.MemberRequiredException;
import com.yris.cowatch.common.exception.UnauthenticatedException;
import java.util.UUID;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * {@link AuthenticatedUser} {@code UUID} 인자를 채운다 — 값이 없으면 401 {@code unauthenticated}, 회원 전용 인자에
 * 비회원이면 403 {@code member-required}. 선택 인자({@code required = false})는 {@code Authorization} 헤더가 없으면
 * null이고, 헤더가 왔는데 값이 없으면(무효·만료) 401이다.
 *
 * <p>속성은 {@link AccessTokenAuthenticationFilter}가 심는다. 토큰이 없거나 검증에 실패한 요청은 속성이 없어 여기서 끊기므로, 인증이 필요한
 * 엔드포인트는 인자를 선언하는 것만으로 보호된다.
 */
public class AuthenticatedUserArgumentResolver implements HandlerMethodArgumentResolver {

  @Override
  public boolean supportsParameter(MethodParameter parameter) {
    return parameter.hasParameterAnnotation(AuthenticatedUser.class)
        && parameter.getParameterType() == UUID.class;
  }

  @Override
  public Object resolveArgument(
      MethodParameter parameter,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest,
      WebDataBinderFactory binderFactory) {
    AuthenticatedUser annotation = parameter.getParameterAnnotation(AuthenticatedUser.class);
    Object userId =
        webRequest.getAttribute(
            AccessTokenAuthenticationFilter.AUTHENTICATED_USER_ID, RequestAttributes.SCOPE_REQUEST);
    if (userId == null) {
      if (!annotation.required() && webRequest.getHeader(HttpHeaders.AUTHORIZATION) == null) {
        return null;
      }
      throw new UnauthenticatedException();
    }
    if (!annotation.guestAllowed()
        && webRequest.getAttribute(
                AccessTokenAuthenticationFilter.AUTHENTICATED_GUEST,
                RequestAttributes.SCOPE_REQUEST)
            != null) {
      throw new MemberRequiredException();
    }
    return userId;
  }
}
