package com.yris.cowatch.common.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 시각의 원천. 코드가 {@code Instant.now()}를 직접 부르지 않고 이 시계를 받아 쓴다 — 끝난 방 24시간 판정·토큰 만료처럼 시각에 걸린 규칙을 테스트가
 * 시계를 바꿔 확인할 수 있게 하기 위해서다.
 */
@Configuration(proxyBeanMethods = false)
public class TimeConfig {

  /** 시스템 시계(UTC). DB에 저장하는 시각도 UTC다. */
  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }
}
