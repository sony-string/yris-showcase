package com.yris.core.auth.dto.interdomain.command;

/**
 * 탈퇴 입력 (FR-13).
 *
 * @param userId AT로 인증된 사용자 — 활성 검사를 이미 통과했다
 * @param refreshToken 세션 종료(블랙리스트 등재)용 동반 RT
 */
public record WithdrawCommand(Long userId, String refreshToken) {}
