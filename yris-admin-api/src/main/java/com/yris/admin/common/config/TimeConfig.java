package com.yris.admin.common.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 시각의 단일 원천.
 *
 * <p>세션 발급·만료 판정·응답에 실리는 만료 시각이 모두 이 시계를 본다. {@code Instant.now()}를 직접 부르면 그 지점만 테스트에서 고정할 수 없어, 만료
 * 경계를 다루는 검사가 실제 시간을 기다리는 형태로 밀려난다.
 */
@Configuration
public class TimeConfig {

  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }
}
