package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.YrisCowatchApplication;
import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 기동 첫 생존 갱신 — 컨텍스트가 만든 생존 갱신 빈이 어느 수명 빈보다도(웹 서버 시작 포함) 먼저 자기 생존 원소를 적는다.
 *
 * <p>컨텍스트를 직접 띄우고 닫으므로 공유 테스트 컨텍스트를 쓰지 않고 이 테스트만의 앱을 띄운다. 가장 먼저 시작하는 수명 빈을 하나 끼워, 그 시작 순간에 Redis의
 * 자기 생존 점수를 읽는다.
 */
class PresenceStartupIntegrationTest {

  private static final AtomicReference<String> INSTANCE = new AtomicReference<>();
  private static final AtomicReference<Double> SCORE_AT_FIRST_START = new AtomicReference<>();

  /** 가장 먼저 시작하는 수명 빈 — 시작하는 순간의 자기 생존 점수를 적어 둔다. */
  @TestConfiguration(proxyBeanMethods = false)
  static class EarliestLifecycle {

    @Bean
    SmartLifecycle earliestLifecycleProbe(
        StringRedisTemplate redis, LocalSessionRegistry registry) {
      return new SmartLifecycle() {
        private volatile boolean running;

        @Override
        public void start() {
          INSTANCE.set(registry.instanceId());
          SCORE_AT_FIRST_START.set(
              redis.opsForZSet().score(PresenceRedisKeys.INSTANCES, registry.instanceId()));
          running = true;
        }

        @Override
        public void stop() {
          running = false;
        }

        @Override
        public boolean isRunning() {
          return running;
        }

        @Override
        public int getPhase() {
          return Integer.MIN_VALUE;
        }
      };
    }
  }

  @Test
  @DisplayName("새 서버는 수명 빈이 하나도 시작하기 전(웹 서버 시작 전) 빈 초기화에서 자기 생존 원소를 적는다")
  void beatsBeforeAnyLifecycleStarts() {
    INSTANCE.set(null);
    SCORE_AT_FIRST_START.set(null);

    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(YrisCowatchApplication.class, EarliestLifecycle.class)
            .profiles("stub")
            .run(
                Stream.concat(
                        Arrays.stream(TestcontainersConfiguration.connectionArguments()),
                        Stream.of("--server.port=0"))
                    .toArray(String[]::new))) {

      assertThat(INSTANCE.get())
          .isEqualTo(context.getBean(LocalSessionRegistry.class).instanceId());
      assertThat(SCORE_AT_FIRST_START.get()).isNotNull();
      assertThat(Integer.MIN_VALUE)
          .isLessThan(WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE)
          .isLessThan(PresenceLifecycle.PHASE);
    }
  }
}
