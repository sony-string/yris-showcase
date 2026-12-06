package com.yris.cowatch.room.service;

import com.yris.cowatch.common.record.RoomRecord;
import java.time.Instant;
import java.util.UUID;

/**
 * 강퇴 기록 — 보류 목록 JSON은 {@code {type: "KICK", roomId, userId, kickedBy, at}}.
 *
 * @param roomId 방
 * @param userId 강퇴된 사용자
 * @param kickedBy 강퇴한 방장
 * @param at 강퇴 시각 — 사건의 시각이다
 */
public record KickRecord(String roomId, UUID userId, UUID kickedBy, Instant at)
    implements RoomRecord {}
