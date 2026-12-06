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
import com.yris.admin.nicknameai.service.NicknameAiThresholdStore.Stored;
import java.math.BigDecimal;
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
 * Redis 계약의 꼴 — 쓰는 명령이 {@code HSET} 한 번인가, 값이 지수 없는 십진 문자열인가, 읽은 값을 어떻게 «설정됨»으로 가르는가, Redis 실패가 어떤
 * 슬러그로 접히는가.
 *
 * <p>실제 노드 위의 왕복은 통합 테스트({@code NicknameAiThresholdIT})가 본다.
 */
class NicknameAiThresholdStoreTest {

  private static final Instant NOW = Instant.parse("2026-10-21T01:00:00.123Z");

  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
  private final NicknameAiThresholdStore store = new NicknameAiThresholdStore(redis);

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({"0.70, 0.7", "0.65, 0.65", "1.00, 1", "1, 1", "0, 0", "0.00, 0", "1E-1, 0.1"})
  @DisplayName("저장 꼴은 끝자리 0 을 지운 지수 없는 십진 문자열이다")
  void formatsPlainDecimal(String value, String expected) {
    assertThat(NicknameAiThresholdStore.format(new BigDecimal(value))).isEqualTo(expected);
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({"0.7, 0.7", "0.650, 0.65", "1, 1", "0, 0", "7E-1, 0.7", "1.000, 1", "0.100, 0.1"})
  @DisplayName("저장된 기준값이 0~1 십진수면 그 값이다")
  void readsValidThreshold(String raw, String expected) {
    assertThat(NicknameAiThresholdStore.threshold(raw)).isEqualByComparingTo(expected);
  }

  @ParameterizedTest(name = "[{0}]")
  @NullSource
  @ValueSource(
      strings = {
        "",
        "abc",
        " 0.7",
        "0.7 ",
        "1.5",
        "-0.1",
        "NaN",
        "Infinity",
        "0,7",
        "0.123",
        "0.655",
        "0.001",
        "1E-3"
      })
  @DisplayName("없거나 십진수가 아니거나 0~1 밖이거나 끝자리 0 을 지운 뒤 소수 셋째 자리 이상이면 «설정되지 않음»(null)이다")
  void ignoresInvalidThreshold(String raw) {
    assertThat(NicknameAiThresholdStore.threshold(raw)).isNull();
  }

  @Test
  @DisplayName("저장된 시각은 ISO-8601 UTC 로 읽히면 그 값, 아니면 null 이다")
  void readsInstant() {
    assertThat(NicknameAiThresholdStore.instant("2026-10-21T01:00:00.123Z")).isEqualTo(NOW);
    assertThat(NicknameAiThresholdStore.instant("어제")).isNull();
    assertThat(NicknameAiThresholdStore.instant(null)).isNull();
  }

  @Test
  @DisplayName("쓰기는 HSET 한 번 — 키 다음에 다섯 칸이 계약 순서·계약 꼴로 실린다")
  @SuppressWarnings("unchecked")
  void writesFiveFieldsInOneHset() {
    RedisConnection connection = mock(RedisConnection.class);
    given(redis.execute(any(RedisCallback.class)))
        .willAnswer(
            invocation -> invocation.<RedisCallback<?>>getArgument(0).doInRedis(connection));

    store.write(new BigDecimal("0.65"), new BigDecimal("0.70"), BigDecimal.ONE, NOW, "admin-example");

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
            "config:nickname-ai:thresholds",
            "inappropriate",
            "0.65",
            "political",
            "0.7",
            "impersonation",
            "1",
            "updatedAt",
            "2026-10-21T01:00:00.123Z",
            "updatedBy",
            "admin-example");
  }

  @Test
  @DisplayName("읽기는 HMGET 한 번 — 칸마다 따로 가른다(깨진 값·없는 칸은 null)")
  @SuppressWarnings("unchecked")
  void readsFiveFieldsInOneHmget() {
    HashOperations<String, String, String> hash = mock(HashOperations.class);
    given(redis.<String, String>opsForHash()).willReturn(hash);
    given(
            hash.multiGet(
                "config:nickname-ai:thresholds",
                List.of("inappropriate", "political", "impersonation", "updatedAt", "updatedBy")))
        .willReturn(Arrays.asList("0.65", null, "abc", "2026-10-21T01:00:00.123Z", "admin-example"));

    assertThat(store.read())
        .isEqualTo(new Stored(new BigDecimal("0.65"), null, null, NOW, "admin-example"));
  }

  @Test
  @DisplayName("Redis 실패는 503 upstream-unavailable 로 접히고 detail 은 예외 클래스 이름만 싣는다")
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
        .hasMessage("threshold store unavailable: RedisConnectionFailureException")
        .satisfies(
            exception ->
                assertThat(((YrisException) exception).getErrorCode())
                    .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE));
    assertThatThrownBy(() -> store.write(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, NOW, "a"))
        .isInstanceOf(NicknameAiException.class)
        .hasMessage("threshold store unavailable: QueryTimeoutException");
  }
}
