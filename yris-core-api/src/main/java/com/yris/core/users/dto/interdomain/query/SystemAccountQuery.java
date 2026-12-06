package com.yris.core.users.dto.interdomain.query;

import java.util.UUID;

/** 시스템 계정 첫 RT 발급 전의 계정 판정 입력 — 경로에서 받은 대외 식별자다. */
public record SystemAccountQuery(UUID uid) {}
