package com.yris.cowatch.room.dto.api.external.request;

import java.util.UUID;

/**
 * 대체 구현의 방장 교체 요청.
 *
 * @param userId 새 방장 — 그 방 참여자여야 한다
 */
public record StubHostRequest(UUID userId) {}
