package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;

/**
 * 입장 판정에 드는 방 상태 — 한 번의 파이프라인으로 읽는다. 입장 코드 대조 밖으로 넘기지 않는다.
 *
 * @param status 방 상태
 * @param visibility 방 종류
 * @param joinCodeHash 입장 코드 해시 — 비번방만, 공개방은 null
 * @param kicked 요청자가 강퇴 set에 있는지
 */
public record JoinGate(
    RoomStatus status, RoomVisibility visibility, String joinCodeHash, boolean kicked) {

  /** 해시를 가린다 — 이 record가 로그·예외 메시지에 실려도 해시가 나가지 않게. */
  @Override
  public String toString() {
    return "JoinGate[status=%s, visibility=%s, joinCodeHash=%s, kicked=%s]"
        .formatted(status, visibility, joinCodeHash == null ? null : "***", kicked);
  }
}
