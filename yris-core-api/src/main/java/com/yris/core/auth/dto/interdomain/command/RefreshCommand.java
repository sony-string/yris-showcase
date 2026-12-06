package com.yris.core.auth.dto.interdomain.command;

/** 세션 갱신 입력 — RT 쿠키 값 하나다(FR-16). */
public record RefreshCommand(String refreshToken) {}
