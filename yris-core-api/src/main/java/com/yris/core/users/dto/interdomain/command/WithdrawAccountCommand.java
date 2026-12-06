package com.yris.core.users.dto.interdomain.command;

/**
 * 탈퇴 입력 — 세팅하는 것은 {@code users.deleted_at} 하나다(§6 D-1).
 *
 * <p>{@code credential}·{@code user_profiles}·읽음 이력 두 축은 자체 상태 컬럼 없이 부모를 따르므로 이 트랜잭션의 갱신 대상이 아니다.
 */
public record WithdrawAccountCommand(Long userId) {}
