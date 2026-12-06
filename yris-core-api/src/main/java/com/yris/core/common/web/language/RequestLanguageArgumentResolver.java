package com.yris.core.common.web.language;

import com.yris.core.common.Language;
import com.yris.core.common.web.YrisHeaders;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * {@link RequestLanguage} 파라미터를 채운다 — 헤더 둘과 쿼리 {@code lang}을 읽어 {@link RequestLanguages}에 넘기기만 한다.
 */
public class RequestLanguageArgumentResolver implements HandlerMethodArgumentResolver {

  static final String LANG_PARAM = "lang";

  @Override
  public boolean supportsParameter(MethodParameter parameter) {
    return parameter.hasParameterAnnotation(RequestLanguage.class)
        && parameter.getParameterType() == Language.class;
  }

  @Override
  public Object resolveArgument(
      MethodParameter parameter,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest,
      WebDataBinderFactory binderFactory) {
    return RequestLanguages.resolve(
        webRequest.getHeader(HttpHeaders.ACCEPT_LANGUAGE),
        webRequest.getHeader(YrisHeaders.DISPLAY_LANGUAGE),
        webRequest.getParameter(LANG_PARAM));
  }
}
