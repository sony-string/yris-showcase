package com.yris.core.common.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.search.Search;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.metrics.CoreMetric;
import software.amazon.awssdk.http.HttpMetric;
import software.amazon.awssdk.metrics.MetricCollection;
import software.amazon.awssdk.metrics.MetricCollector;

/**
 * 느린 DynamoDB 호출의 카운터·구간 판정 — SDK가 넘기는 측정값 모양(호출 → 시도 → HTTP 클라이언트)을 그대로 만들어 넣는다.
 *
 * <p>실제 SDK가 이 모양으로 넘기는지는 로컬 기동에서 확인했다(호출당 측정값 묶음 하나, 시도마다 자식 하나, 그 아래 HTTP 클라이언트 자식 하나).
 */
class DynamoDbCallSignalTest {

  private final MeterRegistry meterRegistry = new SimpleMeterRegistry();
  private final DynamoDbCallSignal signal = new DynamoDbCallSignal(meterRegistry);

  @Test
  @DisplayName("상한보다 빠른 호출은 세지 않는다")
  void fastCallIsIgnored() {
    signal.publish(call("BatchGetItem", 299, 0, 5, 200));

    assertThat(Search.in(meterRegistry).name(DynamoDbCallSignal.COUNTER).counters()).isEmpty();
  }

  @Test
  @DisplayName("자격 증명 받기가 가장 길면 stage=credentials로 센다")
  void credentialsStage() {
    signal.publish(call("BatchGetItem", 3600, 3200, 5, 300));

    assertThat(count("BatchGetItem", "credentials")).isEqualTo(1.0);
  }

  @Test
  @DisplayName("연결 잡기가 가장 길면 stage=connection으로 센다")
  void connectionStage() {
    signal.publish(call("GetItem", 700, 0, 600, 680));

    assertThat(count("GetItem", "connection")).isEqualTo(1.0);
  }

  @Test
  @DisplayName("둘 다 짧으면 나머지 구간(서명·전송·서버 응답)으로 센다")
  void otherStage() {
    signal.publish(call("Query", 900, 2, 3, 890));

    assertThat(count("Query", "other")).isEqualTo(1.0);
  }

  @Test
  @DisplayName("클라이언트에 건 신호는 caller=request로 센다")
  void requestCaller() {
    signal.publish(call("GetItem", 700, 0, 600, 680));

    assertThat(meterRegistry.get(DynamoDbCallSignal.COUNTER).tag("caller", "request").counters())
        .hasSize(1);
  }

  @Test
  @DisplayName("연결 유지 요청 몫은 같은 카운터를 caller=keep_alive로 따로 센다")
  void keepAliveCaller() {
    signal.forKeepAlive().publish(call("DescribeEndpoints", 500, 0, 450, 480));

    assertThat(count("DescribeEndpoints", "connection", "keep_alive")).isEqualTo(1.0);
    assertThat(
            Search.in(meterRegistry)
                .name(DynamoDbCallSignal.COUNTER)
                .tag("caller", "request")
                .counters())
        .isEmpty();
  }

  @Test
  @DisplayName("전체 시간이 없는 측정값은 무시하고 예외도 내지 않는다")
  void missingTotalIsIgnored() {
    MetricCollector collector = MetricCollector.create("ApiCall");
    collector.reportMetric(CoreMetric.OPERATION_NAME, "GetItem");

    assertThatCode(() -> signal.publish(collector.collect())).doesNotThrowAnyException();
    assertThat(Search.in(meterRegistry).name(DynamoDbCallSignal.COUNTER).counters()).isEmpty();
  }

  private double count(String operation, String stage) {
    return count(operation, stage, "request");
  }

  private double count(String operation, String stage, String caller) {
    return meterRegistry
        .get(DynamoDbCallSignal.COUNTER)
        .tag("operation", operation)
        .tag("stage", stage)
        .tag("caller", caller)
        .counter()
        .count();
  }

  private static MetricCollection call(
      String operation, long totalMs, long credentialsMs, long acquireMs, long serviceCallMs) {
    MetricCollector call = MetricCollector.create("ApiCall");
    call.reportMetric(CoreMetric.OPERATION_NAME, operation);
    call.reportMetric(CoreMetric.API_CALL_DURATION, Duration.ofMillis(totalMs));
    call.reportMetric(CoreMetric.CREDENTIALS_FETCH_DURATION, Duration.ofMillis(credentialsMs));
    call.reportMetric(CoreMetric.RETRY_COUNT, 0);
    MetricCollector attempt = call.createChild("ApiCallAttempt");
    attempt.reportMetric(CoreMetric.SERVICE_CALL_DURATION, Duration.ofMillis(serviceCallMs));
    MetricCollector http = attempt.createChild("HttpClient");
    http.reportMetric(HttpMetric.CONCURRENCY_ACQUIRE_DURATION, Duration.ofMillis(acquireMs));
    return call.collect();
  }
}
