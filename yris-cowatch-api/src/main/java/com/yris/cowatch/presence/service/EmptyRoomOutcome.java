package com.yris.cowatch.presence.service;

/** 빈 방 만료 처리 결과. */
public enum EmptyRoomOutcome {
  /** 방을 끝냈다 — 원소 셋을 지운다. */
  ENDED,
  /** 방이 이미 없다 — 원소 셋을 지운다. */
  ROOM_GONE,
  /** 다시 한다 — 원소를 미룬다. */
  RETRY
}
