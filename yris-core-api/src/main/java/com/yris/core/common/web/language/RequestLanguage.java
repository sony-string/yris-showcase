package com.yris.core.common.web.language;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 요청의 언어를 컨트롤러 파라미터로 받는다 — {@link com.yris.core.common.Language}에만 붙인다.
 *
 * <p>판정 규칙은 {@link RequestLanguages} 한 곳에 있다: {@code Accept-Language} → 화면 표시 언어 헤더 → {@code
 * ?lang=} → 영어 순으로 보고, 값이 없거나 깨졌을 때만 다음 단계로 넘어간다. 지원하지 않는 언어는 영어다. 어느 단계도 400을 내지 않는다 — 기본값을 고르는
 * 자리에서 쓰기 때문이다.
 */
@Documented
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface RequestLanguage {}
