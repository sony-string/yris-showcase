package com.yris.core.common.config;

import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.statsd.StatsdMeterRegistry;
import java.util.Set;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 지표 내보내기 — StatsD(datadog 방식)로는 {@code yris.}로 시작하는 앱 지표, 커넥션 풀 지표 다섯 개(게이지 넷과 대기 시간 초과 카운터), 요청
 * 스레드 지표 세 개만 보낸다.
 *
 * <p>{@code yris.} 지표는 응답이 200으로 나가 응답만으로는 안 보이는 이상을 세는 카운터다 — 노출 구성이 없어 가이드가 빈 채로 나감, 가이드 열람 가능
 * 여부·게시 상한을 판정하지 못함, 게시 번역 게이트가 샘. 전부 정상 상태의 기대값이 0이라 Datadog 모니터가 0 초과를 알린다. 여기서 막으면 이 카운터들은 어디에도
 * 닿지 않는다. 태그는 유한한 값(원인·언어)만 쓰는 규약이라 통째로 열어도 시계열이 늘지 않는다 — 작품 ID처럼 계속 느는 값을 태그로 다는 지표가 생기면 이 필터가 아니라
 * 그 지표를 고친다.
 *
 * <p>풀 지표는 풀이 바닥났는지(사용 중·유휴·대기·최대·대기 시간 초과) 보려는 것이다 — RDS 지표는 DB 전체 연결 수만 알고 이 앱의 풀에서 몇 개가 기다리는지는
 * 모른다. JVM·HTTP 기본 지표는 dd-java-agent가 이미 보내고, 여기서 또 내보내면 사이드카 에이전트의 사용자 지표 과금 단위만 수백 개로 는다.
 * 획득·생성·사용 시간 타이머는 하나가 지표 여러 개로 펼쳐져 뺐다.
 *
 * <p>요청 스레드 지표(사용 중·현재·최대, 태그 {@code name}은 커넥터)는 부하가 실렸을 때 요청 스레드가 모자라 줄을 서는지 보려는 것이다 — 응답시간이 늘어도
 * DB가 느린 건지 스레드가 바닥난 건지 응답만으로는 가를 수 없다. {@code server.tomcat.mbeanregistry.enabled}가 켜져야 생긴다.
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

  static final Set<String> EXPORTED_TOMCAT_METRICS =
      Set.of("tomcat.threads.busy", "tomcat.threads.current", "tomcat.threads.config.max");

  static MeterFilter exportFilter() {
    return MeterFilter.denyUnless(
        id ->
            id.getName().startsWith(EXPORTED_PREFIX)
                || EXPORTED_POOL_METRICS.contains(id.getName())
                || EXPORTED_TOMCAT_METRICS.contains(id.getName()));
  }

  @Bean
  MeterRegistryCustomizer<StatsdMeterRegistry> exportedMetricsToStatsd() {
    return registry -> registry.config().meterFilter(exportFilter());
  }
}
