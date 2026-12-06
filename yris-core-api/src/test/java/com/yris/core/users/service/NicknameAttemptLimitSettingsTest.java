package com.yris.core.users.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;

import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.users.service.NicknameAttemptLimitSettings.Limit;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 거절 시도 한도 설정 읽기 — 칸 해석(ASCII 정수·범위), 칸마다 Redis 값 → 마지막 값 → 기본값으로 물러서는 규칙, 설정을 못 읽어도 판정을 이어 가는 것,
 * 상태가 바뀔 때만 남기는 로그(SPEC-FDH-327-api §3.3, 케이스 35·36).
 */
@ExtendWith(MockitoExtension.class)
class NicknameAttemptLimitSettingsTest {

  @Mock private StringRedisTemplate redisTemplate;
  @Mock private HashOperations<String, Object, Object> hashOperations;

  private NicknameAttemptLimitSettings settings;

  @BeforeEach
  void setUp() {
    settings =
        new NicknameAttemptLimitSettings(NicknameAttemptLimitProperties.defaults(), redisTemplate);
  }

  @Test
  @DisplayName("키·칸 이름은 어드민 서버와 맞춘 계약 그대로다")
  void keyAndFieldsFollowContract() {
    assertThat(NicknameAttemptLimitSettings.KEY).isEqualTo("config:nickname-ai:attempt-limit");
    assertThat(NicknameAttemptLimitSettings.FIELDS)
        .containsExactly("maxRejections", "windowMinutes");
  }

  @Nested
  @DisplayName("Redis 값")
  class RedisValues {

    @Test
    @DisplayName("두 칸을 HMGET 한 번으로 읽어 쓴다 — 경계값(1·100, 1·1440)도 받는다")
    void readsBothFields() {
      givenRedis("3", "30");
      assertThat(settings.current()).isEqualTo(new Limit(3, 30));

      givenRedis("1", "1440");
      assertThat(settings.current()).isEqualTo(new Limit(1, 1440));

      givenRedis("100", "1");
      assertThat(settings.current()).isEqualTo(new Limit(100, 1));
    }
  }

  @Nested
  @DisplayName("깨진 칸")
  class BrokenFields {

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {"0", "101", "5.0", " 5", "5 ", "+5", "-5", "１０", "abc", ""})
    @DisplayName("횟수 칸이 정수가 아니거나 1~100 밖이면(전각 숫자·부호·공백 포함) 그 칸만 마지막 값, 없으면 기본값이다")
    void brokenMaxRejectionsFallsBack(String raw) {
      givenRedis("3", "30");
      settings.current();

      try (CapturedLogs logs = CapturedLogs.of(NicknameAttemptLimitSettings.class)) {
        givenRedis(raw, "45");

        assertThat(settings.current()).isEqualTo(new Limit(3, 45));
        assertThat(logs.warnings()).singleElement().asString().contains("maxRejections");
      }
    }

    @Test
    @DisplayName("칸이 지워져도 마지막 값을 쓴다")
    void missingFieldKeepsLastKnown() {
      givenRedis("3", "30");
      settings.current();
      givenRedis(null, "30");

      assertThat(settings.current()).isEqualTo(new Limit(3, 30));
    }
  }

  @Nested
  @DisplayName("Redis 장애")
  class RedisFailure {

    @Test
    @DisplayName("WARN은 읽지 못하게 될 때 한 번, 다시 읽히면 INFO 한 번이다")
    void logsOnStateChangeOnly() {
      try (CapturedLogs logs = CapturedLogs.of(NicknameAttemptLimitSettings.class)) {
        willThrow(new QueryTimeoutException("redis timeout")).given(redisTemplate).opsForHash();
        settings.current();
        settings.current();
        assertThat(logs.warnings()).singleElement().asString().contains("읽지 못했다");

        givenRedis("3", "30");
        settings.current();
        assertThat(logs.infos()).anyMatch(message -> message.contains("다시 읽었다"));
      }
    }
  }

  @Nested
  @DisplayName("기본값 속성")
  class Defaults {

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(ints = {0, 101})
    @DisplayName("max-rejections가 1~100 밖이면 기동에서 깨진다")
    void rejectsMaxRejectionsOutOfRange(int value) {
      assertThatThrownBy(() -> new NicknameAttemptLimitProperties(value, null))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("max-rejections");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(ints = {0, 1441})
    @DisplayName("window-minutes가 1~1440 밖이면 기동에서 깨진다")
    void rejectsWindowOutOfRange(int value) {
      assertThatThrownBy(() -> new NicknameAttemptLimitProperties(null, value))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("window-minutes");
    }
  }

  private void givenRedis(String maxRejections, String windowMinutes) {
    willReturn(hashOperations).given(redisTemplate).opsForHash();
    willReturn(Arrays.asList(maxRejections, windowMinutes))
        .given(hashOperations)
        .multiGet(NicknameAttemptLimitSettings.KEY, NicknameAttemptLimitSettings.FIELDS);
  }
}
