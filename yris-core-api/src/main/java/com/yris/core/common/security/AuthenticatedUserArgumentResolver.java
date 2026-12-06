package com.yris.core.common.security;

import com.yris.core.common.exception.UnauthenticatedException;
import java.util.Optional;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * {@link AuthenticatedUser} 파라미터를 채운다 — {@code Long}이면 값이 없을 때 401 {@code unauthenticated}.
 *
 * <p>속성은 {@link AccessTokenAuthenticationFilter}가 심는다. 필터가 통과시킨 요청이라도 속성이 없으면(토큰 없음·서명/만료 실패·탈퇴 계정)
 * 여기서 끊기므로, 인증이 필요한 엔드포인트는 파라미터를 선언하는 것만으로 보호된다.
 *
 * <p><b>{@code Optional<Long>}은 optional 인증이다</b>(FDH-116) — 열람 경로가 인증 이상에 닫히면 안 되는 엔드포인트(fail-open
 * · auth.md)가 쓴다. 값이 없으면 401 대신 {@code Optional.empty()}로 익명임을 알린다.
 */
public class AuthenticatedUserArgumentResolver implements HandlerMethodArgumentResolver {

  @Override
  public boolean supportsParameter(MethodParameter parameter) {
    if (!parameter.hasParameterAnnotation(AuthenticatedUser.class)) {
      return false;
    }
    return Long.class.isAssignableFrom(parameter.getParameterType())
        || Optional.class == parameter.getParameterType();
  }

  @Override
  public Object resolveArgument(
      MethodParameter parameter,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest,
      WebDataBinderFactory binderFactory) {
    Object userId =
        webRequest.getAttribute(
            AccessTokenAuthenticationFilter.AUTHENTICATED_USER_ID, RequestAttributes.SCOPE_REQUEST);
    if (Optional.class == parameter.getParameterType()) {
      return Optional.ofNullable(userId);
    }
    if (userId == null) {
      throw new UnauthenticatedException("인증이 필요합니다.");
    }
    return userId;
  }
}
