package com.yris.cowatch.room.dto.interdomain.result;

/**
 * RDS에 행이 있는 방의 지금 상태 — 행이 없는 방은 결과에 오지 않는다.
 *
 * @param roomId 대외 방 ID
 * @param status {@code LIVE}·{@code ENDED}
 */
public record RoomStatusResult(String roomId, String status) {}
