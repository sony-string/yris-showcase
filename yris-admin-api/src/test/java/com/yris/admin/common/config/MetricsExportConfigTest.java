package com.yris.admin.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * StatsD로 나가는 지표가 감사 기록 실패 카운터와 풀 지표 다섯 개뿐인가.
 *
 * <p>필터가 넓어지면 기동도 기능도 그대로라 드러나는 곳이 Datadog 사용자 지표 과금뿐이다. 그래서 통과·차단을 이름으로 못박는다.
 */
class MetricsExportConfigTest {

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

  {
    registry.config().meterFilter(MetricsExportConfig.exportFilter());
  }

  @Test
  @DisplayName("yris. 지표와 풀 지표 다섯 개는 통과한다")
  void exportsYrisAndPoolGauges() {
    registry.counter("yris.audit.record.failed").increment();
    AtomicInteger value = new AtomicInteger(1);
    for (String name : MetricsExportConfig.EXPORTED_POOL_METRICS) {
      registry.gauge(name, Tags.of("pool", "admin"), value);
    }

    assertThat(registry.find("yris.audit.record.failed").counter()).isNotNull();
    for (String name : MetricsExportConfig.EXPORTED_POOL_METRICS) {
      assertThat(registry.find(name).tag("pool", "admin").gauge()).as(name).isNotNull();
    }
  }

  @Test
  @DisplayName("풀 타이머·JVM·HTTP 기본 지표는 막는다")
  void blocksEverythingElse() {
    registry.timer("hikaricp.connections.acquire", "pool", "admin");
    registry.gauge("hikaricp.connections", Tags.of("pool", "admin"), new AtomicInteger(1));
    registry.gauge("jvm.memory.used", new AtomicInteger(1));
    registry.timer("http.server.requests");

    assertThat(registry.find("hikaricp.connections.acquire").timer()).isNull();
    assertThat(registry.find("hikaricp.connections").gauge()).isNull();
    assertThat(registry.find("jvm.memory.used").gauge()).isNull();
    assertThat(registry.find("http.server.requests").timer()).isNull();
  }

  /**
   * 운영 프로파일의 공통 태그 — 실제 application.yaml을 읽는다.
   *
   * <p>instance_id가 빠지거나 고정값이 되면 태스크 여럿의 게이지가 Datadog에서 서로 덮어 한 대 값만 남는다. 컨텍스트를 두 번 띄워 값이 매번 다른지
   * 본다.
   */
  @Test
  @DisplayName("운영 프로파일은 모든 지표에 service·env와 기동마다 다른 instance_id를 단다")
  void prodProfileTagsMetersPerInstance() {
    ApplicationContextRunner prod =
        new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(
                AutoConfigurations.of(
                    MetricsAutoConfiguration.class, SimpleMetricsExportAutoConfiguration.class))
            .withPropertyValues("spring.profiles.active=prod");
    List<String> instanceIds = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      prod.run(
          context -> {
            Counter probe = context.getBean(MeterRegistry.class).counter("yris.probe");
            assertThat(probe.getId().getTag("service")).isEqualTo("admin-api");
            assertThat(probe.getId().getTag("env")).isEqualTo("prod");
            instanceIds.add(probe.getId().getTag("instance_id"));
          });
    }
    assertThat(instanceIds).hasSize(2).doesNotContainNull().doesNotHaveDuplicates();
  }
}
