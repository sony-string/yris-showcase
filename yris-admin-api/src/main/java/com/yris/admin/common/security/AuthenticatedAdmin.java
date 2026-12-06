package com.yris.admin.common.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 현재 세션이 나르는 계정 ID를 핸들러 파라미터로 받는다.
 *
 * <p>검수·게시 계약이 요구하는 행위자 이름의 원천이다. <strong>클라이언트 입력에서 받지 않는다</strong> — 바디나 헤더로 받으면 누구든 남의 이름으로 기록을
 * 남길 수 있다.
 *
 * @see AuthenticatedAdminArgumentResolver
 */
@Documented
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface AuthenticatedAdmin {}
