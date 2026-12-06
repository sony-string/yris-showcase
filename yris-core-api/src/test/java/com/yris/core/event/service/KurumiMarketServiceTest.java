package com.yris.core.event.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

import com.yris.core.event.dto.interdomain.result.KurumiMarketResult;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult.IndexQuote;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult.MarketStatus;
import com.yris.core.event.exception.KurumiMarketUnavailableException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 시장 지수를 들고 있는 규칙 — 1분 안엔 다시 읽지 않고, 동시에 와도 한 번만 읽고, 실패하면 24시간까지 마지막 값을 주고, 그것도 없으면 503.
 *
 * <p>원천은 가짜로 바꾸고 시계는 손으로 돌린다.
 */
class KurumiMarketServiceTest {

  private static final Instant START = Instant.parse("2026-10-29T05:20:00Z");
  private static final Duration TTL = Duration.ofMinutes(1);
  private static final Duration BACKOFF = Duration.ofSeconds(10);
  private static final Duration MAX_STALE = Duration.ofHours(24);

  private final MutableClock clock = new MutableClock(START);
  private final KurumiMarketSource source = mock(KurumiMarketSource.class);
  private final KurumiMarketService service =
      new KurumiMarketService(source, clock, TTL, BACKOFF, MAX_STALE);

  @Test
  @DisplayName("1분 안에 다시 물으면 원천을 부르지 않고 들고 있던 값을 준다")
  void servesCachedWithinTtl() {
    given(source.fetch()).willReturn(market("2580.12"));

    assertThat(service.market()).isEqualTo(market("2580.12"));
    clock.advance(Duration.ofSeconds(59));
    assertThat(service.market()).isEqualTo(market("2580.12"));

    then(source).should(times(1)).fetch();
  }

  @Test
  @DisplayName("1분이 지나면 다시 읽어 새 값을 준다")
  void refetchesAfterTtl() {
    given(source.fetch()).willReturn(market("2580.12"), market("2590.00"));

    service.market();
    clock.advance(TTL);

    assertThat(service.market()).isEqualTo(market("2590.00"));
    then(source).should(times(2)).fetch();
  }

  @Test
  @DisplayName("다시 읽기에 실패하면 마지막 값을 준다")
  void servesLastValueOnFailure() {
    given(source.fetch())
        .willReturn(market("2580.12"))
        .willThrow(new IllegalStateException("원천 막힘"));

    service.market();
    clock.advance(TTL);

    assertThat(service.market()).isEqualTo(market("2580.12"));
  }

  @Test
  @DisplayName("실패한 뒤 10초 동안은 다시 읽지 않고, 지나면 다시 읽는다")
  void backsOffAfterFailure() {
    given(source.fetch())
        .willReturn(market("2580.12"))
        .willThrow(new IllegalStateException("원천 막힘"))
        .willReturn(market("2600.00"));

    service.market();
    clock.advance(TTL);
    service.market();
    clock.advance(Duration.ofSeconds(9));
    assertThat(service.market()).isEqualTo(market("2580.12"));
    then(source).should(times(2)).fetch();

    clock.advance(Duration.ofSeconds(1));
    assertThat(service.market()).isEqualTo(market("2600.00"));
    then(source).should(times(3)).fetch();
  }

  @Test
  @DisplayName("마지막 값은 읽은 지 24시간까지만 준다 — 넘으면 503")
  void lastValueExpiresAfterMaxStale() {
    given(source.fetch())
        .willReturn(market("2580.12"))
        .willThrow(new IllegalStateException("원천 막힘"));

    service.market();
    clock.advance(MAX_STALE);
    assertThat(service.market()).isEqualTo(market("2580.12"));

    clock.advance(Duration.ofSeconds(1));
    assertThatThrownBy(service::market).isInstanceOf(KurumiMarketUnavailableException.class);
  }

  @Test
  @DisplayName("한 번도 읽지 못했으면 503이다")
  void unavailableWithoutAnyValue() {
    given(source.fetch()).willThrow(new IllegalStateException("원천 막힘"));

    assertThatThrownBy(service::market).isInstanceOf(KurumiMarketUnavailableException.class);
  }

  @Test
  @DisplayName("값이 없을 때 동시에 여러 요청이 와도 원천은 한 번만 부르고, 모두 그 값을 받는다")
  void concurrentColdRequestsFetchOnce() throws Exception {
    CountDownLatch fetching = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger calls = new AtomicInteger();
    given(source.fetch())
        .willAnswer(
            invocation -> {
              calls.incrementAndGet();
              fetching.countDown();
              assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
              return market("2580.12");
            });

    int requests = 8;
    ExecutorService pool = Executors.newFixedThreadPool(requests);
    try {
      List<Future<KurumiMarketResult>> results = new ArrayList<>();
      results.add(pool.submit(service::market));
      assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();
      for (int i = 1; i < requests; i++) {
        results.add(pool.submit(service::market));
      }
      release.countDown();

      for (Future<KurumiMarketResult> result : results) {
        assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo(market("2580.12"));
      }
      assertThat(calls).hasValue(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName("다시 읽는 중에 온 요청은 기다리지 않고 들고 있던 값을 받는다")
  void requestsDuringRefetchGetLastValue() throws Exception {
    CountDownLatch fetching = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger calls = new AtomicInteger();
    given(source.fetch())
        .willAnswer(
            invocation -> {
              if (calls.incrementAndGet() == 1) {
                return market("2580.12");
              }
              fetching.countDown();
              assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
              return market("2590.00");
            });
    service.market();
    clock.advance(TTL);

    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<KurumiMarketResult> refetching = pool.submit(service::market);
      assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();

      assertThat(service.market()).isEqualTo(market("2580.12"));

      release.countDown();
      assertThat(refetching.get(5, TimeUnit.SECONDS)).isEqualTo(market("2590.00"));
      assertThat(calls).hasValue(2);
    } finally {
      pool.shutdownNow();
    }
  }

  private static KurumiMarketResult market(String kospi) {
    return new KurumiMarketResult(
        List.of(
            new IndexQuote(
                "KOSPI", new BigDecimal(kospi), new BigDecimal("-47.30"), new BigDecimal("-1.80")),
            new IndexQuote(
                "KOSDAQ",
                new BigDecimal("742.55"),
                new BigDecimal("3.10"),
                new BigDecimal("0.42"))),
        MarketStatus.OPEN,
        START);
  }

  private static final class MutableClock extends Clock {

    private volatile Instant now;

    MutableClock(Instant now) {
      this.now = now;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
