package com.yris.cowatch.common.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * REST 핸들러 인자에 인증된 사용자 UUID를 넣는다. 토큰이 없거나 무효면 해석기가 401 {@code unauthenticated}로 응답한다.
 *
 * <p>{@link #required()}가 false면 {@code Authorization}이 없을 때 null(비회원)을 넣고, 왔는데 무효일 때만 401이다.
 *
 * @see AuthenticatedUserArgumentResolver
 */
@Documented
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface AuthenticatedUser {

  /** 토큰이 꼭 있어야 하는지 — false면 비회원도 받는다. */
  boolean required() default true;

  /**
   * 비회원 토큰도 받을지. {@code false}면 비회원 요청을 403 {@code member-required}로 끊는다 — 방 만들기·차단처럼 회원만 쓰는 기능이다.
   * 회원과 시스템 계정은 그대로 통과한다.
   */
  boolean guestAllowed() default true;
}
