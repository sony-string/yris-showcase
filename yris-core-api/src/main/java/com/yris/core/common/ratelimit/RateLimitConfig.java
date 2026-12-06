package com.yris.core.common.ratelimit;

import com.yris.core.common.security.AccessTokenAuthenticationFilter;
import java.util.List;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 레이트리밋 필터 배선 — <b>순서</b>가 설정의 본체다.
 *
 * <p>인증 필터가 먼저 서야 계정 단위 규칙이 성립한다(그 필터가 심은 식별자를 키로 쓴다). 순서를 선언하지 않으면 두 필터의 상대 순서가 빈 등록 순서에 좌우되고,
 * 어긋나도 증상은 「계정 규칙이 아무 요청에도 안 걸림」이라 조용하다.
 *
 * <p>필터를 전 경로에 붙이고 대상은 규칙이 정한다 — 등록 경로와 규칙 경로가 두 벌이 되면 한쪽만 고쳐도 알 수 없다.
 */
@Configuration(proxyBeanMethods = false)
public class RateLimitConfig {

  /** 인증 필터 다음 자리. 숫자 자체보다 인증 필터보다 크다는 것이 계약이다. */
  static final int RATE_LIMIT_FILTER_ORDER = AccessTokenAuthenticationFilter.FILTER_ORDER + 10;

  @Bean
  public RateLimitFilter rateLimitFilter(
      RateLimitProperties properties,
      List<RateLimitKeyResolver> keyResolvers,
      RedisTokenBucket tokenBucket) {
    return new RateLimitFilter(properties, keyResolvers, tokenBucket);
  }

  @Bean
  public FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(
      RateLimitFilter rateLimitFilter) {
    FilterRegistrationBean<RateLimitFilter> registration =
        new FilterRegistrationBean<>(rateLimitFilter);
    registration.addUrlPatterns("/*");
    registration.setOrder(RATE_LIMIT_FILTER_ORDER);
    return registration;
  }
}
