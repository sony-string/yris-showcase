package com.yris.core.common.ratelimit;

import com.yris.core.common.exception.RateLimitedException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 경로가 없는 레이트리밋 규칙을 이름으로 센다 — 같은 경로에서 요청의 뜻에 따라 한도가 갈리는 자리용이다.
 *
 * <p>필터는 경로와 메서드만 보고 규칙을 고르므로 본문이나 쿠키 검증 결과로 한도를 가를 수 없다. 그런 자리는 서비스가 뜻을 판정한 뒤 여기를 부른다. 규칙은 경로 규칙과
 * 같은 설정 목록({@code yris.rate-limit.rules})에 두고 같은 버킷·같은 429 모양을 쓴다 — 한도의 원천이 두 곳으로 갈리지 않는다.
 *
 * <p>설정에 그 이름이 없거나 키 값이 없으면 세지 않고 통과시킨다. 카운터 장애도 통과다({@link RedisTokenBucket}).
 */
@Slf4j
@Component
public class NamedRateLimiter {

  private final Map<String, RateLimitProperties.Rule> rules;
  private final RedisTokenBucket tokenBucket;

  public NamedRateLimiter(RateLimitProperties properties, RedisTokenBucket tokenBucket) {
    this.rules =
        properties.rules().stream()
            .filter(rule -> rule.path() == null)
            .collect(
                Collectors.toUnmodifiableMap(
                    RateLimitProperties.Rule::name, Function.identity(), (first, second) -> first));
    this.tokenBucket = tokenBucket;
  }

  /**
   * 그 이름의 경로 없는 규칙이 설정에 모두 있는지 본다 — 쓰는 쪽이 기동 때 부른다.
   *
   * <p>설정에 없으면 그 한도는 아무 요청도 세지 않는다. 그 사실이 요청마다의 경고로만 드러나지 않게 기동을 멈춘다.
   *
   * @throws IllegalStateException 빠진 이름이 있을 때
   */
  public void requireRules(String... ruleNames) {
    List<String> missing =
        Arrays.stream(ruleNames).filter(name -> !rules.containsKey(name)).toList();
    if (!missing.isEmpty()) {
      throw new IllegalStateException(
          "경로 없는 레이트리밋 규칙이 설정(yris.rate-limit.rules)에 없습니다: %s".formatted(missing));
    }
  }

  /**
   * 토큰 하나를 쓴다.
   *
   * @param ruleName 경로 없는 규칙의 이름
   * @param keyValue 세는 단위의 값(IP 등). {@code null}이면 세지 않는다
   * @throws RateLimitedException 한도를 넘었을 때
   */
  public void consume(String ruleName, String keyValue) {
    if (keyValue == null) {
      return;
    }
    RateLimitProperties.Rule rule = rules.get(ruleName);
    if (rule == null) {
      log.warn("설정에 없는 레이트리밋 규칙이라 건너뛴다 — rule={}", ruleName);
      return;
    }
    RedisTokenBucket.Consumption consumption =
        tokenBucket.consume(
            RateLimitFilter.BUCKET_KEY_FORMAT.formatted(rule.name(), keyValue), rule);
    if (!consumption.allowed()) {
      throw new RateLimitedException(consumption.retryAfterSeconds());
    }
  }
}
