package com.yris.cowatch.presence.repository;

/**
 * 주인 없는 쌍 정리 결과.
 *
 * @param roomAbsent 방 상태가 없어 아무것도 쓰지 않았는지
 * @param removed 지운 쌍 수
 * @param graceStarted 지운 쌍이 지금 방장의 마지막 연결이라 방장 유예를 걸었는지
 */
public record OrphanResult(boolean roomAbsent, int removed, boolean graceStarted) {

  /** 유예를 걸지 않은 결과. */
  public OrphanResult(boolean roomAbsent, int removed) {
    this(roomAbsent, removed, false);
  }
}
