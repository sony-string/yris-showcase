package com.yris.cowatch.room.service;

/** 방 단위 복구 스크립트의 결과. */
public enum RestoreResult {
  /** 이 호출이 방 상태를 되살렸다. */
  RESTORED,
  /** 방 상태가 이미 있어 아무것도 쓰지 않았다 — 다른 경로가 먼저 되살렸거나 빠진 적이 없다. */
  SKIPPED
}
