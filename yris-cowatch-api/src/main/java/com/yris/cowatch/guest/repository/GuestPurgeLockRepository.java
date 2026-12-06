package com.yris.cowatch.guest.repository;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * 비회원 정리 잠금 — 짧은 실행 잠금과 날짜별 완료 표지 둘이다.
 *
 * <p>실행 잠금은 도는 동안 다른 대가 함께 돌지 않게 한다. 완료 표지는 그날 이미 끝났음을 남겨 하루 한 번이 되게 한다. 둘을 나누는 것은 도중에 죽었을 때 하루를
 * 통째로 건너뛰지 않게 하려는 것이다 — 실행 잠금은 수명이 짧아 곧 풀리고, 완료 표지는 끝난 회차만 남긴다.
 */
@Repository
public class GuestPurgeLockRepository {

  static final String RUN_KEY = "cowatch:guest-purge:running";
  static final String DONE_KEY_PREFIX = "cowatch:guest-purge:done:";

  /** 완료 표지 수명 — 날짜가 바뀌면 쓸모없지만 시계 차이를 넉넉히 덮는다. */
  static final Duration DONE_TTL = Duration.ofDays(2);

  private static final RedisScript<Long> RELEASE = releaseScript();

  private final StringRedisTemplate redis;

  public GuestPurgeLockRepository(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /** 실행 잠금이 비어 있으면 그 토큰으로 수명만큼 잡는다. */
  public boolean tryAcquireRun(String token, Duration ttl) {
    return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(RUN_KEY, token, ttl));
  }

  /** 그 토큰이 잡은 실행 잠금일 때만 푼다 — 만료 뒤 다른 대가 잡은 잠금을 풀지 않는다. */
  public void releaseRun(String token) {
    redis.execute(RELEASE, List.of(RUN_KEY), token);
  }

  /** 그날의 정리가 끝났는지. */
  public boolean isDone(LocalDate day) {
    return Boolean.TRUE.equals(redis.hasKey(DONE_KEY_PREFIX + day));
  }

  /** 그날의 정리가 끝났음을 남긴다. */
  public void markDone(LocalDate day) {
    redis.opsForValue().set(DONE_KEY_PREFIX + day, "1", DONE_TTL);
  }

  private static RedisScript<Long> releaseScript() {
    DefaultRedisScript<Long> script = new DefaultRedisScript<>();
    script.setLocation(new ClassPathResource("redis/lock-release.lua"));
    script.setResultType(Long.class);
    return script;
  }
}
