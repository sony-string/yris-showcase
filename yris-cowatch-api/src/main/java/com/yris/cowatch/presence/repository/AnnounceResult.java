package com.yris.cowatch.presence.repository;

/** 방장 알림 선점 결과. */
public enum AnnounceResult {
  /** 방 상태가 없다. */
  ROOM_ABSENT,
  /** 지금 방장 버전보다 옛 버전이다. */
  STALE,
  /** 그 버전은 이미 알렸다. */
  DUPLICATE,
  /** 알린다 — 이 버전을 적었다. */
  ANNOUNCE
}
