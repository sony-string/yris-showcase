package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import java.time.Instant;
import java.util.UUID;

/**
 * 요약에는 있고 열린 방 목록에는 없던 방을 다시 읽은 값 — 끝났는지, 언제 왜 끝났는지.
 *
 * @param roomUid 대외 방 ID
 * @param status 방 상태
 * @param endedAt 종료 시각. 열린 방은 null
 * @param endReason 종료 사유. 열린 방은 null
 * @param cowatchTitleId 같이보기 작품
 * @param visibility 방 종류
 */
public record RoomEndState(
    UUID roomUid,
    RoomStatus status,
    Instant endedAt,
    String endReason,
    long cowatchTitleId,
    RoomVisibility visibility) {}
