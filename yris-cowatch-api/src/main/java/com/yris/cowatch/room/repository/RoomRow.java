package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.room.entity.Room;
import java.time.Instant;
import java.util.UUID;

/**
 * RDS 방 행을 읽은 값 — JPA로 읽든 JDBC로 다시 읽든 서비스가 같은 모양으로 다룬다.
 *
 * @param id 내부 PK
 * @param roomUid 대외 방 ID
 * @param title 방제
 * @param visibility 방 종류
 * @param cowatchTitleId 같이보기 작품
 * @param startCowatchEpisodeId 시작 회차
 * @param endCowatchEpisodeId 끝 회차
 * @param hostUid 지금 방장
 * @param hostVersion 지금 방장 버전
 * @param status 방 상태
 * @param endReason 종료 사유. 열린 방은 null
 * @param createdAt 생성 시각
 * @param endedAt 종료 시각. 열린 방은 null
 * @param createdBySystem 봇이 연 방 — 만든 계정이 시스템 계정이면 참, 방장 위임 뒤에도 그대로
 * @param provider 방 OTT — 만든 뒤 바뀌지 않는다
 */
public record RoomRow(
    long id,
    UUID roomUid,
    String title,
    RoomVisibility visibility,
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    UUID hostUid,
    long hostVersion,
    RoomStatus status,
    String endReason,
    Instant createdAt,
    Instant endedAt,
    boolean createdBySystem,
    OttProvider provider) {

  public static RoomRow of(Room room) {
    return new RoomRow(
        room.getId(),
        room.getRoomUid(),
        room.getTitle(),
        room.getVisibility(),
        room.getCowatchTitleId(),
        room.getStartCowatchEpisodeId(),
        room.getEndCowatchEpisodeId(),
        room.getHostUid(),
        room.getHostVersion(),
        room.getStatus(),
        room.getEndReason(),
        room.getCreatedAt(),
        room.getEndedAt(),
        room.isCreatedBySystem(),
        room.getProvider());
  }

  public boolean isLive() {
    return status == RoomStatus.LIVE;
  }
}
