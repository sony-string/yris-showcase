package com.yris.cowatch.common.room;

/** 방 상태. 방은 {@code LIVE}에서 {@code ENDED}로만 간다. 와이어에서는 이름 문자열이다. */
public enum RoomStatus {
  LIVE,
  ENDED
}
