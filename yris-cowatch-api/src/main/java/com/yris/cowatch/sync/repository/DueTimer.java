package com.yris.cowatch.sync.repository;

/**
 * 때가 된 예약 원소 하나.
 *
 * @param roomId 방
 * @param kind 종류
 * @param score 읽은 점수 — Redis가 준 문자열 그대로. 처리 스크립트가 지금 점수와 같은지 본다
 */
public record DueTimer(String roomId, SyncTimerKind kind, String score) {

  /** 멤버 이름. */
  public String member() {
    return kind.member(roomId);
  }
}
