package com.yris.core.policy.dto.interdomain.query;

/**
 * 동의 버전 판정 입력.
 *
 * <p>소비자는 auth 도메인이다 — OAuth 콜백과 {@code POST /auth/refresh} 두 지점에서 이 판정이 돈다(ARCH §6 D-2 · SD-14).
 */
public record ConsentEvaluationQuery(Long userId) {}
