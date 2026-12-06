package com.yris.cowatch.presence.repository;

import java.time.Instant;

/**
 * 연결 제거 결과.
 *
 * @param outcome 결과
 * @param lastConnection 그 사용자의 그 방 마지막 확장 연결이었는지 — 발행 요청 계기
 * @param viewerCount 제거 뒤 확장 연결로 접속한 사용자 수 — 채팅 전용 연결은 세지 않는다
 * @param graceStarted 방장 유예를 걸었는지
 * @param emptyStarted 빈 방 원소를 새로 걸었는지
 * @param firstConnectedAt 그 사용자의 그 방 마지막 연결(채팅 전용 포함)이 빠져 꺼낸 첫 연결 시각 — 체류시간 사건(FDH-352)의 시작점. 다른
 *     연결이 남았거나 기록이 없으면 null
 */
public record RemoveResult(
    Outcome outcome,
    boolean lastConnection,
    long viewerCount,
    boolean graceStarted,
    boolean emptyStarted,
    Instant firstConnectedAt) {

  /** 첫 연결 시각을 꺼내지 않은 결과. */
  public RemoveResult(
      Outcome outcome,
      boolean lastConnection,
      long viewerCount,
      boolean graceStarted,
      boolean emptyStarted) {
    this(outcome, lastConnection, viewerCount, graceStarted, emptyStarted, null);
  }

  /** 제거 결과. */
  public enum Outcome {
    /** 뺐다. */
    REMOVED,
    /** 없던 쌍이다. */
    ABSENT
  }
}
