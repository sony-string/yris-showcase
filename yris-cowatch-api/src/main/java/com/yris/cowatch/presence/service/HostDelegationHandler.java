package com.yris.cowatch.presence.service;

/** 방장 유예 만료 처리 — 방장 유예·위임이 구현한다. 방 처리 잠금 안 스윕 스레드에서 불린다. */
public interface HostDelegationHandler {

  /**
   * @param expiry 만료된 유예
   * @return 처리 결과 — 스윕이 이어서 할 일을 정한다
   */
  DelegationOutcome onGraceExpired(GraceExpiry expiry);

  /**
   * 지금 방장과 어긋나 지워진 유예의 복구 표시를 스윕이 넘긴다 — 위임이 반영됐는데 기록·방송이 빠졌으면 여기서 잇는다. 예외를 던지면 스윕이 표시를 남긴 채 원소를 미뤄
   * 다시 부른다. 기본은 아무것도 하지 않는다.
   *
   * @param stale 지워진 유예들과 지금 방장
   */
  default void onStaleGrace(StaleGrace stale) {}
}
