package com.yris.core.common.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 인증된 사용자 식별자를 컨트롤러 파라미터로 받는다 — {@code Long}에만 붙인다.
 *
 * <p>이 어노테이션이 붙은 파라미터는 <b>AT 검증과 활성 검사를 모두 통과한</b> 사용자다({@link ActiveUserGuard}). 둘 중 하나라도 어긋나면
 * 핸들러가 호출되지 않고 401 {@code unauthenticated}로 끝난다 — 엔드포인트가 인증 여부를 스스로 판단할 자리를 두지 않는 것이 요점이다.
 */
@Documented
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface AuthenticatedUser {}
