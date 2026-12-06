package com.yris.core.common.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 시각의 단일 출처.
 *
 * <p>정책 최신 버전 판정(발행 예약 제외)·동의 시각·토큰 만료 판정이 전부 서버 시각 기준이다(SPEC §8 시계 왜곡). 서비스가 {@code
 * Instant.now()}를 직접 부르지 않고 이 빈을 받아 쓰면 테스트에서 시각을 고정할 수 있다.
 */
@Configuration
public class TimeConfig {

  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }
}
