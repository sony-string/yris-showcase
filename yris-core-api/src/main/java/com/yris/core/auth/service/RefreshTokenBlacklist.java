package com.yris.core.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * RT 블랙리스트 — Redis {@code auth:user:*} 네임스페이스, 키는 RT의 {@code jti} (auth.md).
 *
 * <p>조회는 <b>재발급 경로에서만</b> 한다 — 일반 요청은 AT의 서명·만료만 보므로 매 요청 Redis 왕복이 없고, 그래서 일반 요청 경로가 Redis 장애와
 * 무관해진다(auth.md 로그아웃·블랙리스트).
 *
 * <p><b>fail-open</b>: Redis가 죽으면 등재 여부를 확인하지 못한 채 재발급을 허용한다(유저 API 확정 정책 — 어드민은 반대로 fail-closed).
 * 유저 인증의 성격이 권한 통제가 아니라 진행도 기억용 개인화라(D-18) 가용성을 택한 결과다. 등재 실패도 마찬가지로 삼킨다 — 탈퇴·로그아웃의 실효는 블랙리스트가 아니라
 * 활성 검사와 AT 잔여 수명이 이미 상한을 걸어 두기 때문이다(§6 D-1).
 *
 * <p>TTL이 RT 잔여 수명이라 키가 스스로 사라진다 — 청소 배치가 없다.
 */
@Slf4j
@Component
public class RefreshTokenBlacklist {

  private static final String KEY_PREFIX = "auth:user:rt:";
  private static final String MARKER = "1";

  private final StringRedisTemplate redisTemplate;
  private final Clock clock;

  public RefreshTokenBlacklist(StringRedisTemplate redisTemplate, Clock clock) {
    this.redisTemplate = redisTemplate;
    this.clock = clock;
  }

  /** 잔여 수명만큼 등재한다. 이미 만료된 RT는 등재하지 않는다 — 어차피 서명 검증에서 떨어진다. */
  public void register(String jti, Instant expiresAt) {
    Duration remaining = Duration.between(clock.instant(), expiresAt);
    if (remaining.isNegative() || remaining.isZero()) {
      return;
    }
    try {
      redisTemplate.opsForValue().set(KEY_PREFIX + jti, MARKER, remaining);
    } catch (RuntimeException e) {
      log.warn("RT 블랙리스트 등재 실패 — jti={} (세션 종료의 실효는 활성 검사가 담보한다)", jti, e);
    }
  }

  public boolean isBlacklisted(String jti) {
    try {
      return Boolean.TRUE.equals(redisTemplate.hasKey(KEY_PREFIX + jti));
    } catch (RuntimeException e) {
      log.warn("RT 블랙리스트 조회 실패 — fail-open으로 재발급을 진행한다. jti={}", jti, e);
      return false;
    }
  }
}
