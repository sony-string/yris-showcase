package com.yris.core.auth.dto.interdomain.command;

/** 로그아웃 입력 — RT가 없거나 무효여도 멱등하게 204다(SPEC §2). */
public record LogoutCommand(String refreshToken) {}
