package com.yris.cowatch.room.repository;

/** 로비 요약 고치기의 결과. */
public enum SummaryPatch {
  /** 고쳤다. */
  PATCHED,
  /** 이미 같은 값이라 쓰지 않았다. */
  SAME,
  /** 요약이 없는 방이라 쓰지 않았다. */
  ABSENT,
  /** 방 상태 hash가 없는 방이라 방장을 쓰지 않았다. */
  NO_STATE
}
