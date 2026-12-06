package com.yris.cowatch.presence.config;

import java.util.Random;
import java.util.random.RandomGenerator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 접속 상태 설정값과 위임 후보 난수. 위임 처리기와 빈 방 처리기는 방장 위임·빈 방 종료가 자기 빈으로 넣는다(기본 빈 없음). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PresenceProperties.class)
public class PresenceConfig {

  /** 위임 후보 중 입장 점수가 같은 사람끼리 섞는 난수 — 여러 스레드가 함께 써도 되는 일반 난수다. 테스트는 고정 시드로 대체한다. */
  @Bean
  public RandomGenerator presenceRandom() {
    return new Random();
  }
}
