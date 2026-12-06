package com.yris.cowatch.room.dto.api.external.request;

import java.util.UUID;

/**
 * 대체 구현의 강퇴 요청.
 *
 * @param userId 강퇴할 참여자 — 요청자는 그 방의 지금 방장이다
 */
public record StubKickRequest(UUID userId) {}
