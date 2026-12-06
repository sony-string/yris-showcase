package com.yris.core.common.ratelimit;

import java.time.Duration;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

/**
 * 규칙·키별 토큰 버킷 — 카운터를 Redis 에 둔다.
 *
 * <p>인메모리로 두면 한도가 태스크 수만큼 곱해진다. 그 상태는 늘어난 태스크 수만큼 조용히 느슨해지므로 배포 구성이 곧 보안 설정이 된다.
 *
 * <p><b>장애 시 통과</b>시킨다 — 유저 경로의 레이트리밋은 남용 완화이지 접근 통제가 아니다. 반대로 막으면 Redis 장애가 문의 접수 전면 중단이 된다. 허니팟과
 * 본문 검증은 그동안에도 그대로 돈다.
 */
@Slf4j
@Component
public class RedisTokenBucket {

  /** 키가 스스로 사라지도록 버킷이 가득 차는 데 걸리는 시간에 여유를 더한다. */
  private static final Duration TTL_MARGIN = Duration.ofMinutes(1);

  private final StringRedisTemplate redisTemplate;
  private final RedisScript<List> consumeScript;

  public RedisTokenBucket(StringRedisTemplate redisTemplate) {
    this.redisTemplate = redisTemplate;
    DefaultRedisScript<List> script = new DefaultRedisScript<>();
    script.setScriptSource(
        new ResourceScriptSource(new ClassPathResource("redis/rate-limit-token-bucket.lua")));
    script.setResultType(List.class);
    this.consumeScript = script;
  }

  /**
   * 토큰 하나를 쓴다.
   *
   * @return 통과 여부와, 막혔다면 다음 토큰까지 남은 시간
   */
  public Consumption consume(String bucketKey, RateLimitProperties.Rule rule) {
    long refillPeriodMillis = rule.refill().period().toMillis();
    long ttlMillis =
        (long) Math.ceil((double) rule.burst() / rule.refill().tokens()) * refillPeriodMillis
            + TTL_MARGIN.toMillis();
    try {
      List<?> result =
          redisTemplate.execute(
              consumeScript,
              List.of(bucketKey),
              String.valueOf(rule.burst()),
              String.valueOf(rule.refill().tokens()),
              String.valueOf(refillPeriodMillis),
              String.valueOf(ttlMillis));
      if (result == null || result.size() < 2) {
        log.warn("레이트리밋 스크립트 응답이 비어 통과시킨다 — rule={}", rule.name());
        return Consumption.pass();
      }
      boolean allowed = ((Number) result.get(0)).intValue() == 1;
      long retryAfterMillis = ((Number) result.get(1)).longValue();
      return allowed ? Consumption.pass() : Consumption.block(retryAfterMillis);
    } catch (RuntimeException e) {
      log.warn("레이트리밋 카운터 접근 실패 — 통과시킨다. rule={}", rule.name(), e);
      return Consumption.pass();
    }
  }

  /** 한 번의 소비 결과. */
  public record Consumption(boolean allowed, long retryAfterMillis) {

    static Consumption pass() {
      return new Consumption(true, 0);
    }

    static Consumption block(long retryAfterMillis) {
      return new Consumption(false, retryAfterMillis);
    }

    /** 응답 헤더에 싣는 초 — 올림하고 최소 1초다(0초는 「지금 다시」로 읽혀 재시도 폭주를 부른다). */
    public long retryAfterSeconds() {
      return Math.max(1, (long) Math.ceil(retryAfterMillis / 1000.0));
    }
  }
}
