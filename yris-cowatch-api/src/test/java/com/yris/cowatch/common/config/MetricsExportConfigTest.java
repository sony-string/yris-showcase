package com.yris.cowatch.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.realtime.RealtimeMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.statsd.StatsdMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.statsd.StatsdMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * StatsD로 나가는 지표가 허용 목록(풀·스레드·실시간·REST 상한·브리지·싱크 부하·같이보기 활동)뿐인가.
 *
 * <p>필터가 넓어지면 기동도 기능도 그대로라 드러나는 곳이 Datadog 사용자 지표 과금뿐이다. 그래서 통과·차단을 이름으로 못박는다.
 */
class MetricsExportConfigTest {

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

  {
    registry.config().meterFilter(MetricsExportConfig.exportFilter());
  }

  @Test
  @DisplayName("풀 지표 다섯 개는 통과한다")
  void exportsPoolGauges() {
    AtomicInteger value = new AtomicInteger(1);
    for (String name : MetricsExportConfig.EXPORTED_POOL_METRICS) {
      registry.gauge(name, Tags.of("pool", "cowatch"), value);
    }

    for (String name : MetricsExportConfig.EXPORTED_POOL_METRICS) {
      assertThat(registry.find(name).tag("pool", "cowatch").gauge()).as(name).isNotNull();
    }
  }

  @Test
  @DisplayName("요청 스레드 지표는 통과한다")
  void exportsTomcatThreadGauges() {
    AtomicInteger value = new AtomicInteger(1);
    for (String name : MetricsExportConfig.EXPORTED_TOMCAT_METRICS) {
      registry.gauge(name, Tags.of("name", "http-nio-8080"), value);
    }

    for (String name : MetricsExportConfig.EXPORTED_TOMCAT_METRICS) {
      assertThat(registry.find(name).tag("name", "http-nio-8080").gauge()).as(name).isNotNull();
    }
  }

  @Test
  @DisplayName("실행기 지표는 실시간 수신·송신·채팅 실행기 것만 통과한다")
  void exportsOnlyRealtimeExecutors() {
    AtomicInteger value = new AtomicInteger(1);
    for (String executor :
        List.of(
            "clientInboundChannelExecutor",
            "clientOutboundChannelExecutor",
            "chat",
            "messageBrokerTaskScheduler")) {
      for (String name : MetricsExportConfig.EXPORTED_EXECUTOR_METRICS) {
        registry.gauge(name, Tags.of("name", executor), value);
      }
      registry.gauge("executor.pool.size", Tags.of("name", executor), value);
    }

    for (String executor : MetricsExportConfig.EXPORTED_EXECUTORS) {
      for (String name : MetricsExportConfig.EXPORTED_EXECUTOR_METRICS) {
        assertThat(registry.find(name).tag("name", executor).gauge())
            .as(name + " " + executor)
            .isNotNull();
      }
      assertThat(registry.find("executor.pool.size").tag("name", executor).gauge()).isNull();
    }
    assertThat(registry.find("executor.active").tag("name", "messageBrokerTaskScheduler").gauge())
        .isNull();
  }

  @Test
  @DisplayName("실시간·REST 상한·브리지·싱크 부하 지표는 태그째 통과한다")
  void exportsLoadDiagnosisMetrics() {
    registry.gauge(RealtimeMetrics.CONNECTIONS, new AtomicInteger(1));
    registry.counter("yris.realtime.closed", "reason", "client").increment();
    registry.counter("yris.realtime.chat.delivery.failed").increment();
    registry.counter("yris.web.busy.rejected").increment();
    registry.counter("yris.bridge.dropped", "reason", "overflow").increment();
    registry.timer("yris.bridge.lag", "domain", "chat");

    assertThat(registry.find(RealtimeMetrics.CONNECTIONS).gauge()).isNotNull();
    assertThat(registry.find("yris.realtime.closed").tag("reason", "client").counter()).isNotNull();
    assertThat(registry.find("yris.realtime.chat.delivery.failed").counter().count()).isEqualTo(1);
    assertThat(registry.find("yris.web.busy.rejected").counter()).isNotNull();
    assertThat(registry.find("yris.bridge.dropped").tag("reason", "overflow").counter())
        .isNotNull();
    assertThat(registry.find("yris.bridge.lag").tag("domain", "chat").timer()).isNotNull();
  }

  @Test
  @DisplayName("같이보기 활동 지표(방 생성·입장·강퇴·열린 방 수·방 종료·싱크 보고)는 태그째 통과한다")
  void exportsActivityMetrics() {
    registry.counter("yris.room.created").increment();
    registry.counter("yris.room.join", "result", "NEW").increment();
    registry.counter("yris.room.kick", "result", "kicked").increment();
    registry.gauge("yris.lobby.live.rooms", new AtomicInteger(3));
    registry
        .counter("yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", "ok")
        .increment();
    registry.counter("yris.sync.op", "type", "play", "result", "accepted").increment();

    assertThat(registry.find("yris.room.created").counter().count()).isEqualTo(1);
    assertThat(registry.find("yris.room.join").tag("result", "NEW").counter()).isNotNull();
    assertThat(registry.find("yris.room.kick").tag("result", "kicked").counter()).isNotNull();
    assertThat(registry.find("yris.lobby.live.rooms").gauge().value()).isEqualTo(3);
    assertThat(
            registry
                .find("yris.presence.room.ended")
                .tags("reason", "EMPTY_TIMEOUT", "result", "ok")
                .counter())
        .isNotNull();
    assertThat(registry.find("yris.sync.op").tags("type", "play", "result", "accepted").counter())
        .isNotNull();
  }

  @Test
  @DisplayName(
      "FDH-336 케이스 39 — bot_room 태그가 붙은 방 생성·입장·방 종료 카운터와 열린 방 수 게이지 두 값이 모두 통과한다"
          + " (yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md §4)")
  void exportsBotRoomTaggedMetrics() {
    // 게이지는 값 객체를 약하게 쥔다 — 단언이 끝날 때까지 여기서 쥔다.
    List<AtomicInteger> gaugeValues = new ArrayList<>();
    for (String botRoom : new String[] {"true", "false"}) {
      registry.counter("yris.room.created", "bot_room", botRoom).increment();
      registry.counter("yris.room.join", "result", "NEW", "bot_room", botRoom).increment();
      registry
          .counter(
              "yris.presence.room.ended",
              "reason",
              "EMPTY_TIMEOUT",
              "result",
              "ok",
              "bot_room",
              botRoom)
          .increment();
      gaugeValues.add(
          registry.gauge(
              "yris.lobby.live.rooms",
              List.of(Tag.of("bot_room", botRoom)),
              new AtomicInteger("true".equals(botRoom) ? 1 : 2)));
    }

    for (String botRoom : new String[] {"true", "false"}) {
      assertThat(registry.find("yris.room.created").tag("bot_room", botRoom).counter()).isNotNull();
      assertThat(
              registry.find("yris.room.join").tags("result", "NEW", "bot_room", botRoom).counter())
          .isNotNull();
      assertThat(
              registry
                  .find("yris.presence.room.ended")
                  .tags("reason", "EMPTY_TIMEOUT", "result", "ok", "bot_room", botRoom)
                  .counter())
          .isNotNull();
    }
    assertThat(registry.find("yris.lobby.live.rooms").tag("bot_room", "true").gauge().value())
        .isEqualTo(1);
    assertThat(registry.find("yris.lobby.live.rooms").tag("bot_room", "false").gauge().value())
        .isEqualTo(2);
    assertThat(gaugeValues).hasSize(2);
  }

  @Test
  @DisplayName("목록 밖 yris. 지표·타이머·풀 타이머·JVM·HTTP 기본 지표는 막는다")
  void blocksEverythingElse() {
    registry.counter("yris.room.restored", "trigger", "join").increment();
    registry.counter("yris.sync.rejected", "reason", "not-host").increment();
    registry.counter("yris.presence.handover", "result", "delegated").increment();
    registry.timer("yris.sync.sweep.duration");
    registry.timer("yris.bridge.control.confirm", "kind", "end", "result", "ack");
    registry.timer("hikaricp.connections.acquire", "pool", "cowatch");
    registry.gauge("hikaricp.connections", Tags.of("pool", "cowatch"), new AtomicInteger(1));
    registry.gauge("jvm.memory.used", new AtomicInteger(1));
    registry.timer("http.server.requests");

    assertThat(registry.find("yris.room.restored").counter()).isNull();
    assertThat(registry.find("yris.sync.rejected").counter()).isNull();
    assertThat(registry.find("yris.presence.handover").counter()).isNull();
    assertThat(registry.find("yris.sync.sweep.duration").timer()).isNull();
    assertThat(registry.find("yris.bridge.control.confirm").timer()).isNull();
    assertThat(registry.find("hikaricp.connections.acquire").timer()).isNull();
    assertThat(registry.find("hikaricp.connections").gauge()).isNull();
    assertThat(registry.find("jvm.memory.used").gauge()).isNull();
    assertThat(registry.find("http.server.requests").timer()).isNull();
  }

  /**
   * 운영 프로파일의 태그 — 실제 application.yaml을 읽는다.
   *
   * <p>운영엔 CloudWatch 레지스트리가 함께 떠서, 태그가 StatsD 밖으로 새면 오토스케일이 보는 연결 수 게이지의 차원이 바뀐다. 그 자리를 다른 레지스트리
   * 하나로 세워 태그가 거기엔 없는지 본다. instance_id는 컨텍스트를 두 번 띄워 매번 다른지 본다.
   */
  @Test
  @DisplayName("운영 프로파일은 StatsD 지표에만 service·env와 기동마다 다른 instance_id를 단다")
  void prodProfileTagsOnlyStatsdMetersPerInstance() {
    ApplicationContextRunner prod =
        new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(
                AutoConfigurations.of(
                    MetricsAutoConfiguration.class,
                    CompositeMeterRegistryAutoConfiguration.class,
                    StatsdMetricsExportAutoConfiguration.class))
            .withUserConfiguration(MetricsExportConfig.class)
            .withBean("otherRegistry", SimpleMeterRegistry.class, SimpleMeterRegistry::new)
            .withPropertyValues("spring.profiles.active=prod");
    List<String> instanceIds = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      prod.run(
          context -> {
            Gauge.builder("hikaricp.connections.active", () -> 1)
                .tag("pool", "cowatch")
                .register(context.getBean(MeterRegistry.class));

            Gauge exported =
                context
                    .getBean(StatsdMeterRegistry.class)
                    .get("hikaricp.connections.active")
                    .gauge();
            assertThat(exported.getId().getTag("service")).isEqualTo("cowatch-api");
            assertThat(exported.getId().getTag("env")).isEqualTo("prod");
            instanceIds.add(exported.getId().getTag("instance_id"));

            Gauge other =
                context
                    .getBean("otherRegistry", SimpleMeterRegistry.class)
                    .get("hikaricp.connections.active")
                    .gauge();
            assertThat(other.getId().getTags()).containsExactly(Tag.of("pool", "cowatch"));
          });
    }
    assertThat(instanceIds).hasSize(2).doesNotContainNull().doesNotHaveDuplicates();
  }
}
