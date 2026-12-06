package com.yris.cowatch.discord.repository;

import java.time.Duration;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/** 디스코드 맞추기 작업의 Redis 잠금 — 도메인 칸 {@code cowatch:discord:*}. */
@Repository
public class DiscordRedisRepository {

  /** 맞추기 잠금. 수명은 주기와 같다. */
  public static final String EVENTS_LOCK = "cowatch:discord:lock:events";

  private static final RedisScript<Long> LOCK_RELEASE = lockRelease();

  private final StringRedisTemplate redis;

  public DiscordRedisRepository(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /**
   * @return 맞추기 잠금을 잡았는지
   */
  public boolean tryLock(String token, Duration ttl) {
    return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(EVENTS_LOCK, token, ttl));
  }

  /** 토큰이 같을 때만 맞추기 잠금을 푼다. */
  public void releaseLock(String token) {
    redis.execute(LOCK_RELEASE, List.of(EVENTS_LOCK), token);
  }

  private static RedisScript<Long> lockRelease() {
    DefaultRedisScript<Long> script = new DefaultRedisScript<>();
    script.setLocation(new ClassPathResource("redis/lock-release.lua"));
    script.setResultType(Long.class);
    return script;
  }
}
