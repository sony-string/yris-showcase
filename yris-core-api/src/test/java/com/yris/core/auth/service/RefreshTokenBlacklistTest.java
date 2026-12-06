package com.yris.core.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** 블랙리스트의 TTL 계산과 <b>fail-open</b> — Redis 장애가 재발급을 막지 않는다(auth.md). */
@ExtendWith(MockitoExtension.class)
class RefreshTokenBlacklistTest {

  private static final Instant NOW = Instant.parse("2026-07-22T00:00:00Z");
  private static final String JTI = "e1b0c4de-0000-0000-0000-000000000000";

  @Mock private StringRedisTemplate redisTemplate;
  @Mock private ValueOperations<String, String> valueOperations;

  private RefreshTokenBlacklist blacklist;

  @BeforeEach
  void setUp() {
    blacklist = new RefreshTokenBlacklist(redisTemplate, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Nested
  @DisplayName("등재")
  class Register {

    @Test
    @DisplayName("잔여 수명만큼만 TTL을 건다")
    void usesRemainingLifetimeAsTtl() {
      given(redisTemplate.opsForValue()).willReturn(valueOperations);

      blacklist.register(JTI, NOW.plus(Duration.ofDays(3)));

      verify(valueOperations).set("auth:user:rt:" + JTI, "1", Duration.ofDays(3));
    }

    @Test
    @DisplayName("이미 만료된 RT는 등재하지 않는다")
    void skipsExpiredToken() {
      blacklist.register(JTI, NOW.minusSeconds(1));

      verify(redisTemplate, never()).opsForValue();
    }

    @Test
    @DisplayName("Redis가 죽어도 예외를 밖으로 내보내지 않는다")
    void swallowsRedisFailure() {
      given(redisTemplate.opsForValue()).willThrow(new QueryTimeoutException("redis down"));

      assertThatCode(() -> blacklist.register(JTI, NOW.plus(Duration.ofDays(3))))
          .doesNotThrowAnyException();
    }
  }

  @Nested
  @DisplayName("조회")
  class Lookup {

    @Test
    @DisplayName("등재된 jti를 찾는다")
    void findsRegisteredToken() {
      given(redisTemplate.hasKey("auth:user:rt:" + JTI)).willReturn(true);

      assertThat(blacklist.isBlacklisted(JTI)).isTrue();
    }

    @Test
    @DisplayName("Redis 장애 시 fail-open으로 등재되지 않은 것으로 본다")
    void failsOpen() {
      given(redisTemplate.hasKey(anyString())).willThrow(new QueryTimeoutException("redis down"));

      assertThat(blacklist.isBlacklisted(JTI)).isFalse();
    }
  }
}
