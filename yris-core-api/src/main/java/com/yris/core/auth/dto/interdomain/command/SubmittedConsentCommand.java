package com.yris.core.auth.dto.interdomain.command;

/**
 * 제출된 동의 한 건 — (정책 슬러그, 버전).
 *
 * <p>{@code policy} 도메인의 같은 모양 record를 재사용하지 않는 이유는 방향이다: 여기는 auth가 <b>받는</b> 입력이고, 타 도메인 계약으로 변환하는
 * 것은 auth service의 일이다(D-16 룰 ⑤). 웹 경계 → 이 record → policy의 {@code SubmitConsentsCommand} 순으로 두 번
 * 변환된다.
 */
public record SubmittedConsentCommand(String policySlug, int version) {}
