package com.yris.cowatch.room.repository;

/** 입장 스크립트의 판정. */
public enum JoinOutcome {
  /** 방 상태가 Redis에 없다 — RDS로 다시 판정한다. */
  MISSING,
  KICKED,
  /** 이미 참여자다 — 첫 입장 시각은 덮지 않았다. */
  EXISTING,
  /** 새 참여를 허용하지 않은 호출(비번방의 코드 없는 입장)에 비참여자다 — 아무것도 쓰지 않았다. */
  CODE_REQUIRED,
  /** 새 참여다 — {@code RoomJoined}를 한 번 낸다. */
  NEW
}
