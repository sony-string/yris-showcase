package com.yris.core.common.config;

import com.yris.core.common.observability.DynamoDbCallSignal;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.DescribeEndpointsRequest;

/**
 * DynamoDB 연결 유지 — 일정 간격으로 저장소에 가벼운 요청을 동시에 몇 건 보내, 조용할 때도 연결 몇 개를 쓰던 상태로 붙잡아 둔다.
 *
 * <p>연결은 유휴 상한({@link DynamoDbConfig#CONNECTION_MAX_IDLE}) 동안 쓰지 않으면 닫히고(저장소 쪽도 1분 반쯤 쉰 연결을 끊는다),
 * 요청이 와야 새 연결을 맺는다. 연결 하나는 한 번에 요청 하나만 나르므로, 한동안 조용하던 서버에 화면 하나가 저장소 조회를 동시에 여러 건 보내면 그만큼 새 연결을 그
 * 자리에서 맺는다. 그 비용이 가끔 작품 목록의 열람 가능 여부 판정 대기 상한을 넘긴다. 간격을 두 한도보다 짧게 두면 붙잡은 연결은 닫히지 않는다.
 *
 * <p>요청은 {@code DescribeEndpoints}다 — 테이블을 읽지 않아 읽기 요금이 없고, 사용자 요청의 조회(GetItem·BatchGetItem·Query)와
 * 작업 이름이 달라 추적·지표에서 따로 갈린다. 느린 호출 신호도 {@code caller=keep_alive}로 따로 센다. 사용자 요청 경로를 거치지 않으므로 이용
 * 사건·열람 판정 신호는 생기지 않는다.
 *
 * <p>예약 스레드는 요청을 넣기만 하고 기다리지 않는다. 실패는 다음 차례에 다시 보내고, 실패가 시작될 때와 풀릴 때만 한 줄씩 남긴다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "yris.dynamodb.keep-alive.enabled", havingValue = "true")
public class DynamoDbKeepAlive {

  private final DynamoDbAsyncClient dynamoDb;
  private final DescribeEndpointsRequest request;
  private final int connections;
  private final AtomicBoolean failing = new AtomicBoolean();

  public DynamoDbKeepAlive(
      DynamoDbAsyncClient dynamoDb,
      DynamoDbCallSignal callSignal,
      @Value("${yris.dynamodb.keep-alive.connections:4}") int connections) {
    this.dynamoDb = dynamoDb;
    this.connections = connections;
    DynamoDbCallSignal keepAliveSignal = callSignal.forKeepAlive();
    this.request =
        DescribeEndpointsRequest.builder()
            .overrideConfiguration(o -> o.addMetricPublisher(keepAliveSignal))
            .build();
  }

  /** 연결 수만큼 동시에 보낸다 — 한 번에 나가야 연결이 그 수만큼 쓰인다. */
  @Scheduled(
      initialDelayString = "${yris.dynamodb.keep-alive.initial-delay:PT0S}",
      fixedDelayString = "${yris.dynamodb.keep-alive.interval:PT30S}")
  public void keepConnections() {
    CompletableFuture<?>[] calls =
        IntStream.range(0, connections)
            .mapToObj(i -> dynamoDb.describeEndpoints(request))
            .toArray(CompletableFuture[]::new);
    CompletableFuture.allOf(calls).whenComplete((done, failed) -> report(failed));
  }

  private void report(Throwable failed) {
    if (failed == null) {
      if (failing.compareAndSet(true, false)) {
        log.info("DynamoDB 연결 유지 요청이 다시 성공합니다");
      }
      return;
    }
    if (failing.compareAndSet(false, true)) {
      log.warn("DynamoDB 연결 유지 요청이 실패했습니다 — 다음 차례에 다시 보냅니다", failed);
    }
  }
}
