package com.yris.core.auth.dto.interdomain.command;

import java.util.UUID;

/** 시스템 계정 첫 RT 발급 입력 — 경로에서 형식 검사를 마친 계정 대외 식별자 하나다(ARCH-FDH-336 §5 ②). */
public record SystemAccountRefreshTokenCommand(UUID uid) {}
