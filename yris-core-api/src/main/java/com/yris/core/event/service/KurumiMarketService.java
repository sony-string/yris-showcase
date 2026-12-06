package com.yris.core.event.service;

import com.yris.core.event.dto.interdomain.result.KurumiMarketResult;
import com.yris.core.event.exception.KurumiMarketUnavailableException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 쿠루미 이벤트 「오늘의 시장」 — 원천에서 읽은 지수를 서버 메모리에 잠깐 들고 있다가 준다.
 *
 * <p>규칙:
 *
 * <ul>
 *   <li>읽은 값은 {@code ttl}(1분) 동안 다시 읽지 않고 준다. 서버 한 대(태스크)마다 따로 들고 있다.
 *   <li>다시 읽을 때가 되면 요청 하나만 원천을 부른다. 그사이 다른 요청은 들고 있던 값을 바로 받는다. 들고 있는 값이 없으면 그 한 번의 결과를 기다린다 — 동시에
 *       여러 요청이 와도 원천 호출은 한 번이다.
 *   <li>읽기에 실패하면 마지막으로 읽은 값을 준다. 읽은 지 {@code maxStale}(24시간)가 지났거나 한 번도 읽지 못했으면 503 {@code
 *       event-market-unavailable}이다.
 *   <li>실패한 뒤 {@code failureBackoff}(10초) 동안은 다시 읽지 않는다 — 원천이 막혔을 때 요청마다 제한 시간만큼 붙잡히거나 원천을 두드리지 않게.
 * </ul>
 *
 * <p>읽기 실패는 {@value #FAILURE_EVENT} 경고 한 줄로 남긴다. 실패가 이어져도 다시 읽는 간격마다 한 줄이다.
 */
@Slf4j
@Service
public class KurumiMarketService {

  /** 읽기 실패 로그의 이름 — 관측 도구가 이 문자열로 찾는다. */
  static final String FAILURE_EVENT = "event.kurumi.market.fetch.failed";

  private final KurumiMarketSource source;
  private final Clock clock;
  private final Duration ttl;
  private final Duration failureBackoff;
  private final Duration maxStale;

  private final ReentrantLock fetchLock = new ReentrantLock();
  private volatile Fetched lastFetched;
  private volatile Instant nextFetchAt = Instant.MIN;

  @Autowired
  public KurumiMarketService(
      KurumiMarketSource source, KurumiMarketProperties properties, Clock clock) {
    this(source, clock, properties.ttl(), properties.failureBackoff(), properties.maxStale());
  }

  KurumiMarketService(
      KurumiMarketSource source,
      Clock clock,
      Duration ttl,
      Duration failureBackoff,
      Duration maxStale) {
    this.source = source;
    this.clock = clock;
    this.ttl = ttl;
    this.failureBackoff = failureBackoff;
    this.maxStale = maxStale;
  }

  /**
   * 지금 줄 지수.
   *
   * @throws KurumiMarketUnavailableException 원천을 읽지 못했고 쓸 수 있는 마지막 값도 없을 때
   */
  public KurumiMarketResult market() {
    if (!clock.instant().isBefore(nextFetchAt)) {
      if (fetchLock.tryLock()) {
        try {
          fetchIfDue();
        } finally {
          fetchLock.unlock();
        }
      } else if (usable() == null) {
        // 다른 요청이 읽는 중인데 줄 값이 없다 — 그 결과를 기다린다(원천을 한 번 더 부르지 않는다).
        fetchLock.lock();
        try {
          fetchIfDue();
        } finally {
          fetchLock.unlock();
        }
      }
    }
    KurumiMarketResult result = usable();
    if (result == null) {
      throw new KurumiMarketUnavailableException();
    }
    return result;
  }

  /** 잠금 안에서 부른다. 앞선 요청이 방금 읽었거나 실패했으면 다시 부르지 않는다. */
  private void fetchIfDue() {
    Instant now = clock.instant();
    if (now.isBefore(nextFetchAt)) {
      return;
    }
    try {
      KurumiMarketResult fetched = source.fetch();
      lastFetched = new Fetched(fetched, now);
      nextFetchAt = now.plus(ttl);
    } catch (RuntimeException fetchFailed) {
      nextFetchAt = now.plus(failureBackoff);
      Fetched last = lastFetched;
      log.warn(
          "쿠루미 시장 지수를 읽지 못했습니다: event={} lastFetchedAt={} cause={}",
          FAILURE_EVENT,
          last == null ? null : last.fetchedAt(),
          fetchFailed.toString());
    }
  }

  /** 줄 수 있는 값 — 마지막으로 읽은 값이 {@code maxStale} 안이면 그것, 아니면 null. */
  private KurumiMarketResult usable() {
    Fetched last = lastFetched;
    if (last == null || clock.instant().isAfter(last.fetchedAt().plus(maxStale))) {
      return null;
    }
    return last.result();
  }

  private record Fetched(KurumiMarketResult result, Instant fetchedAt) {}
}
