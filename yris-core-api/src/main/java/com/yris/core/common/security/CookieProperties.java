package com.yris.core.common.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 인증 쿠키의 배포 환경 의존값 (SPEC §3).
 *
 * <p>{@code httpOnly}·{@code SameSite=Lax}·{@code Path=/auth}는 고정이라 설정에 두지 않는다 — 바뀌면 그건 배포 환경 차이가
 * 아니라 설계 변경이다. {@code secure}만 갈라 두는 것은 로컬 http 개발 때문이다.
 *
 * @param secure 운영은 true. 로컬 http에서 false로 내리면 브라우저가 쿠키를 저장한다
 * @param stateTtl OAuth {@code state} 쿠키 수명 10분 — 인가 화면 체류 시간의 상한이다
 */
@ConfigurationProperties(prefix = "yris.auth.cookie")
public record CookieProperties(boolean secure, Duration stateTtl) {}
