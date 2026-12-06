package com.yris.core.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.core.common.observability.DynamoDbCallSignal;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import software.amazon.awssdk.core.metrics.CoreMetric;
import software.amazon.awssdk.metrics.MetricCollector;
import software.amazon.awssdk.metrics.MetricPublisher;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.DescribeEndpointsRequest;
import software.amazon.awssdk.services.dynamodb.model.DescribeEndpointsResponse;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

/** 연결 유지 요청 — 동시에 보내는 수, 요청에 거는 측정 대상, 실패 처리, 켜고 끄기. */
@ExtendWith(OutputCaptureExtension.class)
class DynamoDbKeepAliveTest {

  private final DynamoDbAsyncClient dynamoDb = mock(DynamoDbAsyncClient.class);
  private final MeterRegistry meterRegistry = new SimpleMeterRegistry();
  private final DynamoDbKeepAlive keepAlive =
      new DynamoDbKeepAlive(dynamoDb, new DynamoDbCallSignal(meterRegistry), 4);

  @Test
  @DisplayName("한 차례에 연결 수만큼 DescribeEndpoints를 보낸다")
  void sendsOneRequestPerConnection() {
    given(dynamoDb.describeEndpoints(any(DescribeEndpointsRequest.class)))
        .willReturn(CompletableFuture.completedFuture(DescribeEndpointsResponse.builder().build()));

    keepAlive.keepConnections();

    verify(dynamoDb, times(4)).describeEndpoints(any(DescribeEndpointsRequest.class));
  }

  @Test
  @DisplayName("요청에 연결 유지 몫 신호를 건다 — 느리면 caller=keep_alive로 센다")
  void requestCarriesKeepAliveSignal() {
    ArgumentCaptor<DescribeEndpointsRequest> sent =
        ArgumentCaptor.forClass(DescribeEndpointsRequest.class);
    given(dynamoDb.describeEndpoints(sent.capture()))
        .willReturn(CompletableFuture.completedFuture(DescribeEndpointsResponse.builder().build()));

    keepAlive.keepConnections();

    List<MetricPublisher> publishers =
        sent.getValue().overrideConfiguration().orElseThrow().metricPublishers();
    assertThat(publishers).hasSize(1);
    MetricCollector slow = MetricCollector.create("ApiCall");
    slow.reportMetric(CoreMetric.OPERATION_NAME, "DescribeEndpoints");
    slow.reportMetric(CoreMetric.API_CALL_DURATION, Duration.ofMillis(500));
    publishers.get(0).publish(slow.collect());
    assertThat(meterRegistry.get(DynamoDbCallSignal.COUNTER).tag("caller", "keep_alive").counters())
        .hasSize(1);
  }

  @Test
  @DisplayName("실패해도 던지지 않고, 실패가 시작될 때와 풀릴 때만 한 줄씩 남긴다")
  void failureIsLoggedOnTransitionsOnly(CapturedOutput output) {
    given(dynamoDb.describeEndpoints(any(DescribeEndpointsRequest.class)))
        .willReturn(
            CompletableFuture.failedFuture(DynamoDbException.builder().message("down").build()));

    assertThatCode(keepAlive::keepConnections).doesNotThrowAnyException();
    keepAlive.keepConnections();

    given(dynamoDb.describeEndpoints(any(DescribeEndpointsRequest.class)))
        .willReturn(CompletableFuture.completedFuture(DescribeEndpointsResponse.builder().build()));
    keepAlive.keepConnections();
    keepAlive.keepConnections();

    assertThat(output.getOut().split("연결 유지 요청이 실패했습니다", -1)).hasSize(2);
    assertThat(output.getOut().split("연결 유지 요청이 다시 성공합니다", -1)).hasSize(2);
  }

  @Test
  @DisplayName("설정을 켠 때만 빈이 생긴다 — 끄면 주기 작업도 없다")
  void createdOnlyWhenEnabled() {
    ApplicationContextRunner runner =
        new ApplicationContextRunner()
            .withBean(DynamoDbAsyncClient.class, () -> dynamoDb)
            .withBean(DynamoDbCallSignal.class, () -> new DynamoDbCallSignal(meterRegistry))
            .withUserConfiguration(DynamoDbKeepAlive.class);

    runner.run(context -> assertThat(context).doesNotHaveBean(DynamoDbKeepAlive.class));
    runner
        .withPropertyValues("yris.dynamodb.keep-alive.enabled=true")
        .run(context -> assertThat(context).hasSingleBean(DynamoDbKeepAlive.class));
  }
}
