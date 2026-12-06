package com.yris.cowatch.common.room;

/** 감사 조회가 본 방 상태. {@code ABSENT}는 Redis에 방 상태가 없다는 뜻이고 끝남·없음 판정은 호출자가 한다. */
public enum RoomAuditStatus {
  LIVE,
  ENDED,
  ABSENT
}
