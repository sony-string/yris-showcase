package com.yris.core.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;

import com.yris.core.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/** 카운터 접근의 성패가 요청에 어떻게 반영되는가 — 특히 장애일 때 막지 않는다는 것. */
@ExtendWith(MockitoExtension.class)
class RedisTokenBucketTest {

  private static final RateLimitProperties.Rule RULE =
      new RateLimitProperties.Rule(
          "visitor-inquiry",
          "/v1/visitors/inquiries/*",
          List.of("POST"),
          "ip",
          3,
          new RateLimitProperties.Refill(1, Duration.ofMinutes(5)),
          true);

  @Mock private StringRedisTemplate redisTemplate;

  @Test
  @DisplayName("토큰이 남아 있으면 통과다")
  void passesWhenTokenRemains() {
    givenScriptResult(List.of(1L, 0L));

    assertThat(bucket().consume("rl:visitor-inquiry:1.1.1.1", RULE).allowed()).isTrue();
  }

  @Test
  @DisplayName("토큰이 없으면 막고 다음 토큰까지 남은 시간을 초로 올려 준다")
  void blocksAndReportsRetryAfter() {
    givenScriptResult(List.of(0L, 2_400L));

    RedisTokenBucket.Consumption consumption = bucket().consume("rl:visitor-inquiry:1.1.1.1", RULE);

    assertThat(consumption.allowed()).isFalse();
    assertThat(consumption.retryAfterSeconds()).isEqualTo(3);
  }

  @Test
  @DisplayName("카운터 접근이 실패하면 통과시키고 경고를 남긴다")
  void passesWhenCounterIsUnavailable() {
    given(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any(), any()))
        .willThrow(new RedisConnectionFailureException("connection refused"));

    try (CapturedLogs logs = CapturedLogs.of(RedisTokenBucket.class)) {
      // 유저 경로의 레이트리밋은 남용 완화이지 접근 통제가 아니다 — 막으면 장애가 기능 중단이 된다.
      assertThat(bucket().consume("rl:visitor-inquiry:1.1.1.1", RULE).allowed()).isTrue();
      assertThat(logs.warnings()).singleElement().asString().contains("visitor-inquiry");
    }
  }

  @Test
  @DisplayName("응답이 비어도 통과시킨다")
  void passesWhenScriptReturnsNothing() {
    givenScriptResult(null);

    assertThat(bucket().consume("rl:visitor-inquiry:1.1.1.1", RULE).allowed()).isTrue();
  }

  private void givenScriptResult(List<Long> result) {
    given(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any(), any()))
        .willReturn(result);
  }

  private RedisTokenBucket bucket() {
    return new RedisTokenBucket(redisTemplate);
  }
}
