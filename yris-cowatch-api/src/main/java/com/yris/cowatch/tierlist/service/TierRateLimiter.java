package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.tierlist.repository.TierRedisKeys;
import com.yris.cowatch.tierlist.repository.TierRedisRepository;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.RateBucket;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** 티어표 레이트리밋 — Redis 토큰 버킷. 버킷 여러 개를 한 번에 보고, 하나라도 비면 아무것도 쓰지 않는다. 이동은 이동 스크립트 안에서 같은 계산을 한다. */
@Component
class TierRateLimiter {

  private final TierRedisRepository redis;
  private final TierProperties.Rates rates;

  TierRateLimiter(TierRedisRepository redis, TierProperties properties) {
    this.redis = redis;
    this.rates = properties.rate();
  }

  TierProperties.Rates rates() {
    return rates;
  }

  /** 버킷 하나. 값이 null이면 그 버킷은 없다(null을 돌려준다). */
  static RateBucket bucket(TierProperties.Rate rate, String action, String scope, Object value) {
    if (value == null) {
      return null;
    }
    return new RateBucket(
        TierRedisKeys.rate(action, scope, value.toString()),
        rate.burst(),
        rate.refill(),
        rate.per().toMillis());
  }

  /**
   * 버킷마다 토큰 하나를 쓴다 — null 버킷은 건너뛴다.
   *
   * @throws TierException {@code rate-limited} — 하나라도 비었으면
   */
  void consume(RateBucket... buckets) {
    List<RateBucket> present = new ArrayList<>();
    for (RateBucket bucket : buckets) {
      if (bucket != null) {
        present.add(bucket);
      }
    }
    if (!redis.consume(present)) {
      throw new TierException(TierErrorCode.RATE_LIMITED);
    }
  }
}
