package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.exception.CowatchException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * 요청 하나의 마감 — 들어온 순간부터 45초(LD-1, SPEC §6.1).
 *
 * <p>ALB 유휴 제한이 60초라 그보다 먼저 끊어야 「화면은 실패, DB는 저장」이 생기지 않는다. 시각은 주입한 {@link Clock}으로 세어 테스트가 가짜 시계로
 * 마감을 넘길 수 있다.
 */
public final class CollectDeadline {

  /** ARCH §2의 50초 안, ALB 60초 안. */
  public static final Duration BUDGET = Duration.ofSeconds(45);

  private final Clock clock;
  private final Instant deadline;

  private CollectDeadline(Clock clock, Instant deadline) {
    this.clock = clock;
    this.deadline = deadline;
  }

  public static CollectDeadline startingNow(Clock clock) {
    return new CollectDeadline(clock, clock.instant().plus(BUDGET));
  }

  /** 남은 시간. 지났으면 0이다. */
  public Duration remaining() {
    Duration left = Duration.between(clock.instant(), deadline);
    return left.isNegative() ? Duration.ZERO : left;
  }

  public boolean passed() {
    return !clock.instant().isBefore(deadline);
  }

  /** 마감을 넘겼으면 504 {@code collect-timeout} — 받은 결과를 버리고 쓰지 않는다. */
  public void requireOpen() {
    if (passed()) {
      throw timeout();
    }
  }

  static CowatchException timeout() {
    return CowatchException.collectTimeout(
        "request exceeded the %ds collect deadline".formatted(BUDGET.toSeconds()));
  }
}
