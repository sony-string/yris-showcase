package com.yris.cowatch.presence.repository;

/**
 * 죽은 서버 정리 한 조각의 결과.
 *
 * @param outcome 결과
 * @param pairs 이번 조각에서 꺼낸 쌍 수
 * @param gracesStarted 이번 조각에서 방장 유예를 건 방 수
 */
public record DeadInstanceResult(Outcome outcome, int pairs, int gracesStarted) {

  /** 유예를 걸지 않은 결과. */
  public DeadInstanceResult(Outcome outcome, int pairs) {
    this(outcome, pairs, 0);
  }

  /** 정리 결과. */
  public enum Outcome {
    /** 생존 점수가 없다 — 이미 정리됐다. */
    ABSENT,
    /** 아직 살아 있다. */
    ALIVE,
    /** 쌍이 남았다 — 이어 부른다. */
    PARTIAL,
    /** 마지막 조각이었다 — 색인·생존 원소를 지웠다. */
    CLEANED
  }
}
