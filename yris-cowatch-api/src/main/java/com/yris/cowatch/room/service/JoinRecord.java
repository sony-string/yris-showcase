package com.yris.cowatch.room.service;

import com.yris.cowatch.common.record.RoomRecord;
import java.time.Instant;
import java.util.UUID;

/**
 * 참여 기록 — 보류 목록 JSON은 {@code {type: "JOIN", roomId, userId, at}}.
 *
 * @param roomId 방
 * @param userId 참여자
 * @param at 첫 입장 시각
 */
public record JoinRecord(String roomId, UUID userId, Instant at) implements RoomRecord {}
