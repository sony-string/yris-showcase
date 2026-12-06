package com.yris.core.users.service;

import com.yris.core.users.exception.NicknameAttemptsExceededException;
import com.yris.core.users.exception.NicknameCheckUnavailableException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 닉네임 저장의 거절 시도 한도 — 회원별 거절 횟수 키 {@code nickname:rejects:<users.id>}로 센다(ARCH-FDH-327 LD-5·LD-6,
 * SPEC §3.3).
 *
 * <p><b>보는 때</b>: 닉네임 판정 스위치가 켜져 있고 저장값과 다른 닉네임을 저장할 때만, 판정 3단계(12시간 제한·목록·AI 앞)에서 본다({@link
 * #check}). 횟수가 한도 이상이면 429 {@code nickname-attempts-exceeded}다. 횟수 키를 읽지 못하면 503 {@code
 * nickname-check-unavailable}이다 — 한도를 확실히 지키는 쪽을 골랐다(장애 때 한도를 끄지 않는다).
 *
 * <p><b>세는 때</b>: 1·5·6단계 거절(닉네임 칸의 400, 금칙어·예약어 422, AI 422) 뒤 한 번 올린다({@link #countRejection}).
 * 429·503과 성공한 저장은 세지 않고, 저장이 성공해도 키를 지우지 않는다. 올리기에 실패하면 WARN만 남기고 원래 거절 응답을 낸다.
 *
 * <p><b>창</b>: 첫 거절(INCR 결과 1)이나 TTL이 없는 키에 그 요청이 읽은 시간 창을 TTL로 건다. 창이 바뀌어도 이미 있는 키의 TTL은 그대로이고 새로
 * 생기는 키부터 새 창을 쓴다. 읽을 때 TTL이 없는 키를 만나면 그 자리에서 창 길이를 건다 — 키가 영원히 남아 회원이 영영 막히지 않게 한다.
 *
 * <p>읽기·올리기는 각각 Lua 한 번이라 값과 TTL이 한 시점의 것이다. 연결은 기준값 읽기와 같은 200ms 전용 연결이다({@link
 * NicknameAiRedisConnection}).
 */
@Slf4j
@Component
public class NicknameAttemptLimit {

  /** 실패 로그의 이름 — 관측 도구가 이 문자열로 찾는다. */
  static final String FAILURE_EVENT = "nickname.attempt-limit.failed";

  /** 회원별 거절 횟수 키의 접두 — 뒤에 {@code users.id}가 붙는다. */
  static final String KEY_PREFIX = "nickname:rejects:";

  /**
   * 횟수와 남은 TTL(ms)을 한 번에 읽는다. 키가 없으면 {@code {0, -2}}다. TTL이 없는 키는 창 길이({@code ARGV[1]}, ms)로
   * PEXPIRE 하고 그 값을 남은 TTL로 돌려준다.
   */
  static final RedisScript<List> READ =
      new DefaultRedisScript<>(
          """
          local count = redis.call('GET', KEYS[1])
          if not count then
            return {0, -2}
          end
          local ttl = redis.call('PTTL', KEYS[1])
          if ttl == -1 then
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
            ttl = tonumber(ARGV[1])
          end
          return {tonumber(count), ttl}
          """,
          List.class);

  /** 횟수를 하나 올린다. 결과가 1이거나 TTL이 없으면 창 길이({@code ARGV[1]}, ms)로 PEXPIRE 한다. 올린 뒤 횟수를 돌려준다. */
  static final RedisScript<Long> INCREMENT =
      new DefaultRedisScript<>(
          """
          local count = redis.call('INCR', KEYS[1])
          if count == 1 or redis.call('PTTL', KEYS[1]) == -1 then
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
          end
          return count
          """,
          Long.class);

  private final NicknameAiProperties properties;
  private final NicknameAttemptLimitSettings settings;
  private final StringRedisTemplate redisTemplate;
  private final Clock clock;

  @Autowired
  public NicknameAttemptLimit(
      NicknameAiProperties properties,
      NicknameAttemptLimitSettings settings,
      NicknameAiRedisConnection redis,
      Clock clock) {
    this(properties, settings, redis.template(), clock);
  }

  /** 테스트가 Redis 계층을 갈아 끼우는 자리 — 연결을 만들지 않는다. */
  NicknameAttemptLimit(
      NicknameAiProperties properties,
      NicknameAttemptLimitSettings settings,
      StringRedisTemplate redisTemplate,
      Clock clock) {
    this.properties = properties;
    this.settings = settings;
    this.redisTemplate = redisTemplate;
    this.clock = clock;
  }

  /** 한도를 보고 세는가 — 닉네임 판정 스위치({@code yris.users.nickname-ai.enabled})다. 꺼져 있으면 보지도 세지도 않는다. */
  public boolean enabled() {
    return properties.enabled();
  }

  /**
   * 판정 3단계 — 한도 설정을 읽고 회원의 거절 횟수를 본다. 한도 이상이면 막는다.
   *
   * @param userId 저장하는 회원({@code users.id})
   * @return 이 판정이 읽은 한도 — 뒤 단계에서 거절되면 {@link #countRejection(long,
   *     NicknameAttemptLimitSettings.Limit)}에 그대로 넘긴다(창 길이는 그 요청이 읽은 값을 쓴다)
   * @throws NicknameAttemptsExceededException 거절 횟수가 한도 이상일 때(429)
   * @throws NicknameCheckUnavailableException 횟수 키를 읽지 못했을 때(503)
   */
  public NicknameAttemptLimitSettings.Limit check(long userId) {
    NicknameAttemptLimitSettings.Limit limit = settings.current();
    List<?> result;
    try {
      result = redisTemplate.execute(READ, List.of(keyOf(userId)), windowMillis(limit));
    } catch (RuntimeException e) {
      throw unavailable(userId, e.getClass().getSimpleName());
    }
    if (result == null
        || result.size() != 2
        || !(result.get(0) instanceof Long count)
        || !(result.get(1) instanceof Long remainingMillis)) {
      throw unavailable(userId, "malformed-result");
    }
    if (count >= limit.maxRejections()) {
      Instant nextAttemptAt = nextAttemptAt(clock.instant(), remainingMillis);
      log.info(
          "닉네임 거절 시도 한도 — userId={}, count={}, nextAttemptAt={}", userId, count, nextAttemptAt);
      throw new NicknameAttemptsExceededException(nextAttemptAt);
    }
    return limit;
  }

  /**
   * 판정 5·6단계의 거절 뒤 — 거절 횟수를 하나 올린다. 실패해도 예외를 내지 않는다(WARN 뒤 원래 응답).
   *
   * @param limit 같은 요청의 3단계가 읽은 한도({@link #check})
   */
  public void countRejection(long userId, NicknameAttemptLimitSettings.Limit limit) {
    try {
      redisTemplate.execute(INCREMENT, List.of(keyOf(userId)), windowMillis(limit));
    } catch (RuntimeException e) {
      log.warn(
          "{} — 거절 횟수를 올리지 못했다. 원래 응답을 그대로 낸다. cause=incr, userId={}, error={}",
          FAILURE_EVENT,
          userId,
          e.getClass().getSimpleName());
    }
  }

  /** 판정 1단계(닉네임 칸 문자 검사 400) 뒤 — 3단계를 지나지 않았으므로 한도 설정을 먼저 한 번 읽고 올린다. 스위치가 꺼져 있으면 아무것도 하지 않는다. */
  public void countRejection(long userId) {
    if (!enabled()) {
      return;
    }
    countRejection(userId, settings.current());
  }

  /**
   * 다시 시도할 수 있는 시각 — 지금 + 남은 TTL을 초로 올린다. 소수 초가 붙지 않고, 그 시각에 다시 보내면 키가 이미 사라져 있다.
   *
   * @param remainingMillis 횟수 키의 남은 TTL(ms)
   */
  static Instant nextAttemptAt(Instant now, long remainingMillis) {
    Instant expiry = now.plusMillis(Math.max(0, remainingMillis));
    Instant whole = expiry.truncatedTo(ChronoUnit.SECONDS);
    return whole.equals(expiry) ? whole : whole.plusSeconds(1);
  }

  static String keyOf(long userId) {
    return KEY_PREFIX + userId;
  }

  private static String windowMillis(NicknameAttemptLimitSettings.Limit limit) {
    return Long.toString(limit.window().toMillis());
  }

  private static NicknameCheckUnavailableException unavailable(long userId, String error) {
    log.warn(
        "{} — 거절 횟수를 읽지 못해 저장을 막는다. cause=read, userId={}, error={}", FAILURE_EVENT, userId, error);
    return new NicknameCheckUnavailableException();
  }
}
