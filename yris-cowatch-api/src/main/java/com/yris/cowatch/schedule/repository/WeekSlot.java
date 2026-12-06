package com.yris.cowatch.schedule.repository;

import com.yris.cowatch.common.room.RoomStatus;

/**
 * 편성 행과 이어진 방의 지금 상태 — 이번 주 조회와 방 잇기의 잠금 조회가 쓴다.
 *
 * @param slot 편성 행
 * @param roomStatus 이어진 방의 상태. 이어진 방이 없거나 방 행을 찾지 못하면 null
 * @param roomEndReason 이어진 방의 종료 사유. 끝나지 않았거나 이어진 방이 없으면 null
 */
public record WeekSlot(ScheduleSlotRow slot, RoomStatus roomStatus, String roomEndReason) {

  /** 마지막 화 완료 종료 사유 — 방 도메인이 쓰는 값 그대로다(방 표 {@code end_reason}). */
  static final String EPISODE_COMPLETED = "EPISODE_COMPLETED";

  /** 종료 사유 없이 — 끝나지 않았거나 이어진 방이 없는 줄. */
  public WeekSlot(ScheduleSlotRow slot, RoomStatus roomStatus) {
    this(slot, roomStatus, null);
  }

  /** 이어진 방이 마지막 화 완료로 끝났다 — 편성은 끝이고 같은 편성으로 다시 열 수 없다. 다른 이유로 끝난 방은 아니다. */
  public boolean roomCompleted() {
    return roomStatus == RoomStatus.ENDED && EPISODE_COMPLETED.equals(roomEndReason);
  }
}
