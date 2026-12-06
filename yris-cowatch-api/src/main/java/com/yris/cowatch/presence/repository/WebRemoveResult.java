package com.yris.cowatch.presence.repository;

import java.time.Instant;

/**
 * 채팅 전용 연결 제거 결과 — 유예·빈 방 원소를 건드리지 않으므로 결과값과 마지막 연결 여부뿐이다.
 *
 * @param outcome 결과 — 확장 연결이나 모르는 쌍이면 {@code ABSENT}
 * @param lastConnection 그 사용자의 그 방 마지막 채팅 전용 연결이었는지 — 발행 요청 계기
 * @param firstConnectedAt 그 사용자의 그 방 마지막 연결(확장 포함)이 빠져 꺼낸 첫 연결 시각 — 체류시간 사건(FDH-352)의 시작점. 다른 연결이
 *     남았거나 기록이 없으면 null
 */
public record WebRemoveResult(
    RemoveResult.Outcome outcome, boolean lastConnection, Instant firstConnectedAt) {

  /** 첫 연결 시각을 꺼내지 않은 결과. */
  public WebRemoveResult(RemoveResult.Outcome outcome, boolean lastConnection) {
    this(outcome, lastConnection, null);
  }
}
