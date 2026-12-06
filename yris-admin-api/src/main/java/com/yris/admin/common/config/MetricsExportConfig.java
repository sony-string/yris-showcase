package com.yris.admin.common.config;

import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.statsd.StatsdMeterRegistry;
import java.util.Set;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 지표 내보내기 — StatsD(datadog 방식)로는 {@code yris.}로 시작하는 지표와 커넥션 풀 지표 다섯 개(게이지 넷과 대기 시간 초과 카운터)만
 * 보낸다(SPEC-FDH-230-api §6.4).
 *
 * <p>JVM·HTTP 기본 지표까지 내보내면 사이드카 에이전트의 사용자 지표 과금 단위가 수백 개로 는다. 경보가 필요한 것은 감사 기록 실패 카운터 하나이고, 풀 지표는
 * 풀이 바닥났는지(사용 중·유휴·대기·최대·대기 시간 초과) 보려는 것이다 — RDS 지표는 DB 전체 연결 수만 알고 풀마다 몇 개가 기다리는지는 모른다. 풀 네 벌이 태그
 * {@code pool}로 갈린다. 획득·생성·사용 시간 타이머는 하나가 지표 여러 개로 펼쳐져 뺐다.
 *
 * <p>내보내기 자체는 {@code management.statsd.metrics.export.enabled}가 켜는 qa·prod에서만 돈다 — 꺼져 있으면 이 커스터마이저를
 * 받을 레지스트리가 없다.
 */
@Configuration(proxyBeanMethods = false)
public class MetricsExportConfig {

  static final String EXPORTED_PREFIX = "yris.";

  static final Set<String> EXPORTED_POOL_METRICS =
      Set.of(
          "hikaricp.connections.active",
          "hikaricp.connections.idle",
          "hikaricp.connections.pending",
          "hikaricp.connections.max",
          "hikaricp.connections.timeout");

  static MeterFilter exportFilter() {
    return MeterFilter.denyUnless(
        id ->
            id.getName().startsWith(EXPORTED_PREFIX)
                || EXPORTED_POOL_METRICS.contains(id.getName()));
  }

  @Bean
  MeterRegistryCustomizer<StatsdMeterRegistry> exportedMetricsToStatsd() {
    return registry -> registry.config().meterFilter(exportFilter());
  }
}
