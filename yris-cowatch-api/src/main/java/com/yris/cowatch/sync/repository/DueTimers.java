package com.yris.cowatch.sync.repository;

import java.util.List;

/**
 * 때가 된 침묵 예약 원소 — 점수 순.
 *
 * @param nowMs 읽은 순간의 Redis 시각
 * @param legacyRemoved 같은 스크립트가 지운 옛 멤버({@code :resend}·{@code :autoplay}·{@code :runtime}) 수
 * @param timers 원소
 */
public record DueTimers(long nowMs, int legacyRemoved, List<DueTimer> timers) {

  public DueTimers {
    timers = List.copyOf(timers);
  }
}
