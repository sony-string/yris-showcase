package com.yris.core.auth.exception;

/**
 * 미달 정책 하나 — 오류 응답의 {@code pendingPolicies} 확장 속성 원소다(SPEC §3).
 *
 * <p>{@code policy} 도메인의 판정 결과({@code ConsentEvaluationResult.PendingPolicy})와 모양이 같지만 별도 타입인 것은
 * 의도다: 예외는 service 레이어가 아니라 도메인 크로스 참조가 금지된 자리라(ArchUnit 룰 5) 타 도메인 계약을 직접 실을 수 없다. 변환은 auth
 * service가 한다.
 */
public record PendingPolicy(String slug, int latestVersion) {}
