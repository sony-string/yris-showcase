package com.yris.core.auth.dto.interdomain.command;

import com.yris.core.common.AuthProvider;

/**
 * OAuth 콜백 입력 (FR-1 · FR-4).
 *
 * @param code provider 인가 코드
 * @param state 콜백 쿼리로 돌아온 값
 * @param stateCookie 시작 시점에 심어 둔 쿠키 값 — 서버 측 저장 없이 이 둘의 대조가 CSRF 방어다(ARCH §1 무상태 원칙)
 */
public record OAuthCallbackCommand(
    AuthProvider provider, String code, String state, String stateCookie) {}
