package com.yris.core.common.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.core.metrics.CoreMetric;
import software.amazon.awssdk.http.HttpMetric;
import software.amazon.awssdk.metrics.MetricCollection;
import software.amazon.awssdk.metrics.MetricPublisher;
import software.amazon.awssdk.metrics.SdkMetric;

/**
 * 느린 DynamoDB 호출을 세고, 어느 구간에서 시간이 갔는지 남긴다 — SDK가 호출마다 넘기는 측정값을 읽는다.
 *
 * <p>평소 호출은 수십 ms인데, 가끔 몇 초씩 걸리는 호출이 작품 목록의 열람 가능 여부 판정을 «모름»으로 만든다. 요청 기록에는 호출 전체 시간만 남아 자격 증명
 * 받기·연결 잡기·서버 응답 중 어디가 느렸는지 가를 수 없다. 그래서 느린 호출에만 세 구간을 나눠 경고 한 줄로 남기고, 가장 오래 걸린 구간을 태그로 단 카운터를 올린다.
 * 정상 상태의 기대값은 0이다.
 *
 * <p>구간: {@code credentials}는 자격 증명 받기, {@code connection}은 연결 풀에서 연결을 받기까지(새 연결이면 맺는 시간 포함),
 * {@code other}는 그 나머지(서명·전송·서버 응답·재시도 대기). 태그 값은 이 셋과 작업
 * 이름(GetItem·BatchGetItem·Query·DescribeEndpoints), 호출한 쪽뿐이다.
 *
 * <p>호출한 쪽({@code caller})은 사용자 요청({@code request})과 연결 유지 요청({@code keep_alive})으로 나뉜다. 클라이언트에 건
 * 신호는 사용자 요청 몫이고, 연결 유지 요청은 요청마다 {@link #forKeepAlive()}를 따로 건다 — SDK는 요청에 건 측정 대상이 있으면 클라이언트 것 대신
 * 그것만 부른다.
 *
 * <p>호출이 끝난 뒤 SDK 스레드에서 불린다 — 대기 상한을 넘겨 판정을 포기한 호출도 끝나는 시점에 실제 시간으로 남는다. 여기서 던지면 SDK가 삼키지만, 측정이 응답을
 * 흔들지 않게 예외를 밖으로 내지 않는다.
 */
@Slf4j
public class DynamoDbCallSignal implements MetricPublisher {

  /** 느린 호출 카운터. 태그 {@code operation}·{@code stage}·{@code caller}. */
  public static final String COUNTER = "yris.dynamodb.call.slow";

  /** 이 시간 이상 걸린 호출을 느리다고 본다 — 작품 목록이 열람 가능 여부를 기다리는 상한과 같다. */
  public static final Duration SLOW_THRESHOLD = Duration.ofMillis(300);

  static final String STAGE_CREDENTIALS = "credentials";
  static final String STAGE_CONNECTION = "connection";
  static final String STAGE_OTHER = "other";

  static final String CALLER_REQUEST = "request";
  static final String CALLER_KEEP_ALIVE = "keep_alive";

  private final MeterRegistry meterRegistry;
  private final String caller;

  /** 사용자 요청 몫 — 클라이언트에 건다. */
  public DynamoDbCallSignal(MeterRegistry meterRegistry) {
    this(meterRegistry, CALLER_REQUEST);
  }

  private DynamoDbCallSignal(MeterRegistry meterRegistry, String caller) {
    this.meterRegistry = meterRegistry;
    this.caller = caller;
  }

  /** 연결 유지 요청 몫 — 같은 카운터를 {@code caller=keep_alive}로 센다. */
  public DynamoDbCallSignal forKeepAlive() {
    return new DynamoDbCallSignal(meterRegistry, CALLER_KEEP_ALIVE);
  }

  @Override
  public void publish(MetricCollection call) {
    try {
      record(call);
    } catch (RuntimeException failed) {
      log.debug("DynamoDB 호출 측정값을 읽지 못했습니다", failed);
    }
  }

  private void record(MetricCollection call) {
    Duration total = first(call, CoreMetric.API_CALL_DURATION);
    if (total == null || total.compareTo(SLOW_THRESHOLD) < 0) {
      return;
    }
    Duration credentials = orZero(first(call, CoreMetric.CREDENTIALS_FETCH_DURATION));
    Duration connection = Duration.ZERO;
    Duration serviceCall = Duration.ZERO;
    for (MetricCollection attempt : call.children()) {
      serviceCall = serviceCall.plus(orZero(first(attempt, CoreMetric.SERVICE_CALL_DURATION)));
      for (MetricCollection http : attempt.children()) {
        connection = connection.plus(orZero(first(http, HttpMetric.CONCURRENCY_ACQUIRE_DURATION)));
      }
    }
    Duration other = total.minus(credentials).minus(connection);
    String stage = slowestStage(credentials, connection, other);
    String operation = String.valueOf(first(call, CoreMetric.OPERATION_NAME));
    Integer retries = first(call, CoreMetric.RETRY_COUNT);

    Counter.builder(COUNTER)
        .tag("operation", operation)
        .tag("stage", stage)
        .tag("caller", caller)
        .register(meterRegistry)
        .increment();
    log.warn(
        "DynamoDB 호출이 느렸습니다: caller={}, operation={}, stage={}, totalMs={}, credentialsMs={},"
            + " connectionMs={}, serviceCallMs={}, retries={}",
        caller,
        operation,
        stage,
        total.toMillis(),
        credentials.toMillis(),
        connection.toMillis(),
        serviceCall.toMillis(),
        retries == null ? 0 : retries);
  }

  @Override
  public void close() {}

  static String slowestStage(Duration credentials, Duration connection, Duration other) {
    if (credentials.compareTo(connection) >= 0 && credentials.compareTo(other) >= 0) {
      return STAGE_CREDENTIALS;
    }
    return connection.compareTo(other) >= 0 ? STAGE_CONNECTION : STAGE_OTHER;
  }

  private static <T> T first(MetricCollection collection, SdkMetric<T> metric) {
    List<T> values = collection.metricValues(metric);
    return values.isEmpty() ? null : values.get(0);
  }

  private static Duration orZero(Duration value) {
    return value == null ? Duration.ZERO : value;
  }
}
