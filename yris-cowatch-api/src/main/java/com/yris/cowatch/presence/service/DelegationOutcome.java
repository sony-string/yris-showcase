package com.yris.cowatch.presence.service;

/** 방장 유예 만료 처리 결과. */
public enum DelegationOutcome {
  /** 위임했다 — 유예 기록과 원소는 위임 완료 스크립트가 정리했다. */
  DELEGATED,
  /** 후보가 없다 — 보류로 바꾼다. */
  NO_CANDIDATE,
  /** 부재 방장이 돌아왔다 — 원소를 지운다. */
  HOST_BACK,
  /** 방이 끝났다 — 원소를 지운다. */
  ROOM_ENDED,
  /** 다시 한다 — 원소를 미룬다. */
  RETRY
}
