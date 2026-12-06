package com.yris.admin.nicknameai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import com.yris.admin.nicknameai.exception.NicknameAiException;
import com.yris.admin.nicknameai.service.NicknameAiAttemptLimitStore.Stored;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.Invocation;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 거절 시도 한도 Redis 계약의 꼴 — 쓰는 명령이 {@code HSET} 한 번인가, 값이 십진 정수 문자열인가, 읽은 값을 어떻게 «설정됨»으로 가르는가, Redis
 * 실패가 어떤 {@code detail}로 접히는가.
 *
 * <p>실제 노드 위의 왕복은 통합 테스트({@code NicknameAiAttemptLimitIT})가 본다.
 */
class NicknameAiAttemptLimitStoreTest {

  private static final Instant NOW = Instant.parse("2026-10-21T01:00:00.123Z");

  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
  private final NicknameAiAttemptLimitStore store = new NicknameAiAttemptLimitStore(redis);

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({"1, 1", "10, 10", "100, 100", "05, 5"})
  @DisplayName("maxRejections — ASCII 숫자만이고 1~100 이면 그 값이다")
  void readsValidMaxRejections(String raw, int expected) {
    assertThat(NicknameAiAttemptLimitStore.maxRejections(raw)).isEqualTo(expected);
  }

  @ParameterizedTest(name = "[{0}]")
  @NullSource
  @ValueSource(
      strings = {"", "0", "101", "5.0", " 5", "5 ", "+5", "-5", "abc", "1e1", "５", "9999999999"})
  @DisplayName("maxRejections — 없거나 정수 꼴이 아니거나 범위 밖이면 «설정되지 않음»(null)이다")
  void ignoresInvalidMaxRejections(String raw) {
    assertThat(NicknameAiAttemptLimitStore.maxRejections(raw)).isNull();
  }

  @Test
  @DisplayName("windowMinutes — 1~1440 만 받는다")
  void readsWindowMinutesRange() {
    assertThat(NicknameAiAttemptLimitStore.windowMinutes("1")).isEqualTo(1);
    assertThat(NicknameAiAttemptLimitStore.windowMinutes("1440")).isEqualTo(1440);
    assertThat(NicknameAiAttemptLimitStore.windowMinutes("0")).isNull();
    assertThat(NicknameAiAttemptLimitStore.windowMinutes("1441")).isNull();
  }

  @Test
  @DisplayName("쓰기는 HSET 한 번 — 키 다음에 네 칸이 계약 순서·계약 꼴로 실린다")
  @SuppressWarnings("unchecked")
  void writesFourFieldsInOneHset() {
    RedisConnection connection = mock(RedisConnection.class);
    given(redis.execute(any(RedisCallback.class)))
        .willAnswer(
            invocation -> invocation.<RedisCallback<?>>getArgument(0).doInRedis(connection));

    store.write(5, 30, NOW, "admin-example");

    List<Invocation> calls = List.copyOf(mockingDetails(connection).getInvocations());
    assertThat(calls).hasSize(1);
    Invocation call = calls.getFirst();
    assertThat(call.getMethod().getName()).isEqualTo("execute");
    assertThat(call.getRawArguments()[0]).isEqualTo("HSET");
    assertThat(
            Arrays.stream((byte[][]) call.getRawArguments()[1])
                .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
                .toList())
        .containsExactly(
            "config:nickname-ai:attempt-limit",
            "maxRejections",
            "5",
            "windowMinutes",
            "30",
            "updatedAt",
            "2026-10-21T01:00:00.123Z",
            "updatedBy",
            "admin-example");
  }

  @Test
  @DisplayName("읽기는 HMGET 한 번 — 칸마다 따로 가른다(깨진 값·없는 칸은 null)")
  @SuppressWarnings("unchecked")
  void readsFourFieldsInOneHmget() {
    HashOperations<String, String, String> hash = mock(HashOperations.class);
    given(redis.<String, String>opsForHash()).willReturn(hash);
    given(
            hash.multiGet(
                "config:nickname-ai:attempt-limit",
                List.of("maxRejections", "windowMinutes", "updatedAt", "updatedBy")))
        .willReturn(Arrays.asList("5", "1441", "nope", "admin-example"));

    assertThat(store.read()).isEqualTo(new Stored(5, null, null, "admin-example"));
  }

  @Test
  @DisplayName("Redis 실패는 503 upstream-unavailable 로 접히고 detail 머리는 attempt limit store 다")
  @SuppressWarnings("unchecked")
  void foldsRedisFailures() {
    HashOperations<String, String, String> hash = mock(HashOperations.class);
    given(redis.<String, String>opsForHash()).willReturn(hash);
    given(hash.multiGet(any(), any()))
        .willThrow(new RedisConnectionFailureException("Unable to connect to 10.0.0.1:6379"));
    given(redis.execute(any(RedisCallback.class)))
        .willThrow(new QueryTimeoutException("Redis command timed out"));

    assertThatThrownBy(store::read)
        .isInstanceOf(NicknameAiException.class)
        .hasMessage("attempt limit store unavailable: RedisConnectionFailureException")
        .satisfies(
            exception ->
                assertThat(((YrisException) exception).getErrorCode())
                    .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE));
    assertThatThrownBy(() -> store.write(5, 30, NOW, "a"))
        .isInstanceOf(NicknameAiException.class)
        .hasMessage("attempt limit store unavailable: QueryTimeoutException");
  }
}
