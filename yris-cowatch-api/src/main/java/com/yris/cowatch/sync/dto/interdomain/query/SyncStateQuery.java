package com.yris.cowatch.sync.dto.interdomain.query;

import java.util.UUID;

/**
 * 동기화 상태 조회.
 *
 * @param roomId 방
 * @param userId 요청자 — 참여자여야 한다
 */
public record SyncStateQuery(String roomId, UUID userId) {}
