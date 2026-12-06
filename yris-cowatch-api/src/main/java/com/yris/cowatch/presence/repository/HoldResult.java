package com.yris.cowatch.presence.repository;

/** 위임 보류 결과. */
public enum HoldResult {
  /** 방 상태가 없다. */
  ABSENT,
  /** 유예 기록이 넘겨받은 (부재 방장, 버전)과 다르다. */
  STALE,
  /** 접속자가 없어 보류로 바꿨다. */
  HELD,
  /** 그 사이 누가 들어왔다 — 유예 원소를 지금으로 다시 넣었다. */
  RETRY
}
