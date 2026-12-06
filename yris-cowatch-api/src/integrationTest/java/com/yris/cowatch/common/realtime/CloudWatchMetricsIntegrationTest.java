package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.cloudwatch2.CloudWatchMeterRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.statsd.StatsdMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/**
 * 운영처럼 CloudWatch·StatsD 반출을 함께 켠 컨텍스트 — 가짜 클라이언트로 레지스트리 모양만 본다. StatsD는 받을 에이전트가 없어도 UDP라 보내기만
 * 하지만, 리눅스에선 받을 곳 없는 localhost:8125의 거절(ICMP)이 reactor-netty WARN으로 찍힌다. 그래서 이 클래스가 끝나면 컨텍스트를 닫는다 —
 * 캐시에 남으면 뒤에 도는 로그 0줄 시험({@code CapturedLogs.root()})에 그 WARN이 섞인다.
 */
@TestPropertySource(
    properties = {
      "yris.realtime.metrics.cloudwatch.enabled=true",
      "yris.realtime.metrics.cloudwatch.namespace=Yris/RealtimeTest",
      "management.statsd.metrics.export.enabled=true"
    })
@Import(FakeCloudWatch.class)
@DirtiesContext
class CloudWatchMetricsIntegrationTest extends RealtimeTestSupport {

  @Autowired CloudWatchMeterRegistry cloudWatch;

  @Autowired StatsdMeterRegistry statsd;

  /** 기본(메모리) 레지스트리 — 합성 레지스트리의 값은 첫 자식 것이라 CloudWatch가 앞이면 0으로 읽힌다. */
  @Autowired SimpleMeterRegistry defaultRegistry;

  private double connectOk() {
    Counter counter = defaultRegistry.find("yris.realtime.connect").tag("result", "ok").counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  @DisplayName("CloudWatch 레지스트리에는 연결 수 게이지 하나만 차원 service로 있고, 기본 레지스트리의 접속 지표는 그대로 센다")
  void exportsOnlyConnectionGauge() throws Exception {
    double okBefore = connectOk();

    connected(U1);
    open();

    Awaitility.await()
        .atMost(Duration.ofSeconds(2))
        .until(() -> cloudWatch.get(RealtimeMetrics.CONNECTIONS).gauge().value() == 2);
    assertThat(cloudWatch.getMeters())
        .extracting(meter -> meter.getId().getName())
        .containsExactly(RealtimeMetrics.CONNECTIONS);
    Meter gauge = cloudWatch.getMeters().getFirst();
    assertThat(gauge.getId().getTags()).containsExactly(Tag.of("service", "yris-cowatch-api"));
    assertThat(connectOk()).isEqualTo(okBefore + 1);
  }

  /**
   * 부하 진단·활동 지표가 실제 앱에서 생기고 허용 목록 밖은 StatsD로 새지 않는다 — 이름 필터는 단위 테스트가 보고, 여기선 Tomcat JMX 등록·Boot 실행기
   * 지표·채팅 실행기 지표와 기동 때 등록되는 열린 방 수 게이지가 붙었는지, 같이 등록되는 대조 청소 카운터·싱크 스윕 타이머는 빠졌는지 본다. 이 컨텍스트는 {@code
   * stub}이라 브리지 지표는 없다.
   */
  @Test
  @DisplayName("StatsD 레지스트리에는 허용 목록 지표만 있고, 요청 스레드·실시간 수신·송신·채팅 실행기·열린 방 수 지표가 실제로 생긴다")
  void statsdExportsAllowlistedMetrics() {
    Set<String> executors =
        Set.of("clientInboundChannelExecutor", "clientOutboundChannelExecutor", "chat");

    // 커넥터 이름은 포트를 따른다 — 운영은 http-nio-8080, 임의 포트로 뜬 테스트는 http-nio-auto-1.
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> statsd.find("tomcat.threads.busy").gauge() != null);
    assertThat(statsd.find("tomcat.threads.config.max").gauges())
        .isNotEmpty()
        .allSatisfy(
            gauge -> {
              assertThat(gauge.getId().getTag("name")).startsWith("http-nio-");
              assertThat(gauge.value()).isEqualTo(200);
            });
    for (String executor : executors) {
      for (String name :
          List.of(
              "executor.active", "executor.queued", "executor.pool.max", "executor.completed")) {
        assertThat(statsd.find(name).tag("name", executor).meter())
            .as(name + " " + executor)
            .isNotNull();
      }
    }
    assertThat(statsd.find(RealtimeMetrics.CONNECTIONS).gauge()).isNotNull();
    assertThat(statsd.find("yris.web.in-flight").gauge()).isNotNull();
    assertThat(statsd.find("yris.sync.load").gauge()).isNotNull();
    assertThat(statsd.find("yris.lobby.live.rooms").gauge()).isNotNull();
    assertThat(statsd.find("hikaricp.connections.active").tag("pool", "cowatch").gauge())
        .isNotNull();

    assertThat(statsd.getMeters())
        .allSatisfy(
            meter -> {
              String name = meter.getId().getName();
              assertThat(name)
                  .matches(
                      "hikaricp\\.connections\\..+|tomcat\\.threads\\..+|executor\\..+"
                          + "|yris\\.(realtime|web|bridge|sync|room|lobby)\\..+"
                          + "|yris\\.presence\\.room\\.ended");
              if (name.startsWith("executor.")) {
                assertThat(meter.getId().getTag("name")).isIn(executors);
              }
            });
    assertThat(statsd.find("executor.pool.size").meter()).isNull();
    assertThat(statsd.find("jvm.memory.used").meter()).isNull();
    assertThat(statsd.find("yris.lobby.reconcile.cleaned").meter()).isNull();
    assertThat(statsd.find("yris.sync.sweep.duration").meter()).isNull();
  }
}
