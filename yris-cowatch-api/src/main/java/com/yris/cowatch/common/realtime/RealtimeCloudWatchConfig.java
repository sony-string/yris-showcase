package com.yris.cowatch.common.realtime;

import io.micrometer.cloudwatch2.CloudWatchConfig;
import io.micrometer.cloudwatch2.CloudWatchMeterRegistry;
import io.micrometer.core.instrument.Clock;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.services.cloudwatch.CloudWatchAsyncClient;

/**
 * 연결 수 게이지 하나를 CloudWatch로 낸다 — 연결 수 오토스케일의 지표다. {@code yris.realtime.metrics.cloudwatch.enabled}일
 * 때만(prod) 뜬다. Boot 4.1은 이 레지스트리를 자동 설정하지 않는다.
 *
 * <p>통과 필터를 이 레지스트리의 설정에 건다 — 필터를 빈으로 두면 모든 레지스트리에 걸려 다른 지표가 사라진다. 차원은 {@code service} 하나(평균이 곧
 * 태스크당 값), 1분 간격. 그 밖 지표는 CloudWatch로 가지 않는다 — StatsD로 Datadog에 가는 지표는 {@code MetricsExportConfig}의
 * 허용 목록이 정한다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "yris.realtime.metrics.cloudwatch.enabled", havingValue = "true")
public class RealtimeCloudWatchConfig {

  static final Duration STEP = Duration.ofMinutes(1);

  /**
   * 기본(메모리) 레지스트리 — CloudWatch 레지스트리 하나만 있으면 Boot가 기본 레지스트리를 만들지 않아, 통과 필터에 걸린 나머지 지표(접속·구독·버림 등)가
   * 어디서도 세지지 않는다. 함께 두면 Boot가 둘을 묶은 합성 레지스트리를 주입 대상으로 세운다.
   */
  @Bean
  public SimpleMeterRegistry realtimeSimpleMeterRegistry() {
    return new SimpleMeterRegistry();
  }

  /** 태스크 역할의 자격 증명·리전으로 만든다. */
  @Bean
  @ConditionalOnMissingBean
  public CloudWatchAsyncClient cloudWatchAsyncClient() {
    return CloudWatchAsyncClient.create();
  }

  /**
   * @param properties 네임스페이스 — 배포 작업의 {@code PutMetricData} 권한 조건 값. 켰는데 비었으면 기동을 멈춘다
   * @param service 차원 {@code service}의 값
   */
  @Bean
  public CloudWatchMeterRegistry realtimeCloudWatchMeterRegistry(
      RealtimeProperties properties,
      CloudWatchAsyncClient client,
      @Value("${spring.application.name}") String service) {
    String namespace = properties.metrics().cloudwatch().namespace();
    if (!StringUtils.hasText(namespace)) {
      throw new IllegalStateException(
          "yris.realtime.metrics.cloudwatch.namespace가 비었습니다 — CloudWatch 반출을 켜면 네임스페이스가 필요합니다");
    }
    CloudWatchConfig config =
        new CloudWatchConfig() {
          @Override
          public String get(String key) {
            return null;
          }

          @Override
          public String namespace() {
            return namespace;
          }

          @Override
          public Duration step() {
            return STEP;
          }
        };
    CloudWatchMeterRegistry registry = new CloudWatchMeterRegistry(config, Clock.SYSTEM, client);
    registry
        .config()
        .meterFilter(MeterFilter.denyUnless(id -> id.getName().equals(RealtimeMetrics.CONNECTIONS)))
        .commonTags("service", service);
    return registry;
  }
}
