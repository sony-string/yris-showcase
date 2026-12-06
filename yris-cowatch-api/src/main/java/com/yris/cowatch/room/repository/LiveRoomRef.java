package com.yris.cowatch.room.repository;

import java.time.Instant;
import java.util.UUID;

/**
 * RDS의 열린 방 하나 — 대조 작업이 요약과 견준다.
 *
 * @param roomUid 대외 방 ID
 * @param createdAt 생성 시각
 */
public record LiveRoomRef(UUID roomUid, Instant createdAt) {}
