package com.yris.admin.testsupport;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * 테스트가 앞으로 돌릴 수 있는 시계.
 *
 * <p>세션 만료는 경계에서만 흥미롭다 — 만료 1초 전과 만료 시각 그 자체가 갈리는지가 요점이고, 실제로 하루를 기다려 확인할 수는 없다. 고정 시계로는 "시간이 흐른
 * 뒤"를 만들 수 없어 앞으로 돌릴 수 있는 시계를 둔다.
 */
public final class MutableClock extends Clock {

  private volatile Instant instant;

  public MutableClock(Instant instant) {
    this.instant = instant;
  }

  public void setInstant(Instant instant) {
    this.instant = instant;
  }

  public void advance(Duration amount) {
    this.instant = this.instant.plus(amount);
  }

  @Override
  public Instant instant() {
    return instant;
  }

  @Override
  public ZoneId getZone() {
    return ZoneOffset.UTC;
  }

  /** 존을 바꿀 일이 없다 — 판정도 저장도 전부 UTC 절대시각이다. */
  @Override
  public Clock withZone(ZoneId zone) {
    return this;
  }
}
