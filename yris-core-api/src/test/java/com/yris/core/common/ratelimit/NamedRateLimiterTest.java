package com.yris.core.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.core.common.exception.RateLimitedException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;

/** 경로 없는 규칙만 이름으로 세고, 못 세는 경우는 통과다. */
@ExtendWith(MockitoExtension.class)
class NamedRateLimiterTest {

  private static final RateLimitProperties.Rule CODE_RULE =
      new RateLimitProperties.Rule(
          "guest-create",
          null,
          List.of(),
          "ip",
          3,
          new RateLimitProperties.Refill(1, Duration.ofMinutes(5)),
          false);

  private static final RateLimitProperties.Rule PATH_RULE =
      new RateLimitProperties.Rule(
          "notify-signup",
          "/v1/notify-signups",
          List.of("POST"),
          "ip",
          3,
          new RateLimitProperties.Refill(1, Duration.ofMinutes(5)),
          false);

  @Mock private RedisTokenBucket tokenBucket;

  private NamedRateLimiter limiter() {
    return new NamedRateLimiter(
        new RateLimitProperties(List.of(PATH_RULE, CODE_RULE)), tokenBucket);
  }

  @Test
  @DisplayName("경로 규칙과 같은 꼴의 버킷 키로 센다")
  void consumesWithFilterBucketKey() {
    given(tokenBucket.consume("rl:guest-create:203.0.113.7", CODE_RULE))
        .willReturn(new RedisTokenBucket.Consumption(true, 0));

    limiter().consume("guest-create", "203.0.113.7");

    verify(tokenBucket).consume("rl:guest-create:203.0.113.7", CODE_RULE);
  }

  @Test
  @DisplayName("한도를 넘으면 429 예외를 내고 Retry-After를 초로 싣는다")
  void throwsWhenBlocked() {
    given(tokenBucket.consume(anyString(), any()))
        .willReturn(new RedisTokenBucket.Consumption(false, 2_400));

    assertThatThrownBy(() -> limiter().consume("guest-create", "203.0.113.7"))
        .isInstanceOfSatisfying(
            RateLimitedException.class,
            blocked ->
                assertThat(blocked.responseHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                    .isEqualTo("3"));
  }

  @Test
  @DisplayName("키 값이 없으면 세지 않고 통과시킨다")
  void passesWithoutKey() {
    assertThatCode(() -> limiter().consume("guest-create", null)).doesNotThrowAnyException();

    verifyNoInteractions(tokenBucket);
  }

  @Test
  @DisplayName("설정에 없는 이름이면 세지 않고 통과시킨다")
  void passesUnknownRule() {
    assertThatCode(() -> limiter().consume("guest-unknown", "203.0.113.7"))
        .doesNotThrowAnyException();

    verifyNoInteractions(tokenBucket);
  }

  @Test
  @DisplayName("경로 규칙은 이름으로 부를 수 없다 — 필터가 이미 센다")
  void ignoresPathRules() {
    limiter().consume("notify-signup", "203.0.113.7");

    verifyNoInteractions(tokenBucket);
  }

  @Test
  @DisplayName("요구한 이름이 경로 없는 규칙으로 모두 있으면 통과한다")
  void requireRulesPassesWhenPresent() {
    assertThatCode(() -> limiter().requireRules("guest-create")).doesNotThrowAnyException();
  }

  @Test
  @DisplayName("요구한 이름이 없거나 경로 규칙이면 빠진 이름을 실어 기동을 멈춘다")
  void requireRulesFailsWhenMissing() {
    assertThatThrownBy(
            () -> limiter().requireRules("guest-create", "guest-reissue", "notify-signup"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("guest-reissue")
        .hasMessageContaining("notify-signup")
        .hasMessageNotContaining("guest-create");
  }
}
