package com.yris.admin.common.security;

import com.yris.admin.common.exception.UnauthenticatedException;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * {@link AuthenticatedAdmin} 파라미터에 인증 인터셉터가 심어 둔 계정 ID를 넣는다.
 *
 * <p>협력자가 없다 — 요청 속성만 읽는다. 그래서 이 리졸버가 컨트롤러 슬라이스에 함께 올라가도 인증 배선을 끌고 오지 않는다.
 */
public class AuthenticatedAdminArgumentResolver implements HandlerMethodArgumentResolver {

  @Override
  public boolean supportsParameter(MethodParameter parameter) {
    return parameter.hasParameterAnnotation(AuthenticatedAdmin.class)
        && String.class.isAssignableFrom(parameter.getParameterType());
  }

  @Override
  public Object resolveArgument(
      MethodParameter parameter,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest,
      WebDataBinderFactory binderFactory) {
    Object accountId =
        webRequest.getAttribute(
            AdminSession.AUTHENTICATED_ACCOUNT_ID, RequestAttributes.SCOPE_REQUEST);
    if (accountId == null) {
      // 보호 경로라면 인터셉터가 이미 걸렀다 — 여기까지 왔다는 것은 그 경로가 화이트리스트에 있다는 뜻이다.
      throw new UnauthenticatedException();
    }
    return accountId;
  }
}
