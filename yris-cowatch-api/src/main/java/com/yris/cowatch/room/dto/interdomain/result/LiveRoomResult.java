package com.yris.cowatch.room.dto.interdomain.result;

import java.time.Instant;

/**
 * RDS에서 열린 방 하나 — 실시간 접속 기능의 1분 대조가 타이머·키를 맞출 방을 고른다.
 *
 * @param roomId 대외 방 ID
 * @param createdAt 생성 시각
 */
public record LiveRoomResult(String roomId, Instant createdAt) {}
