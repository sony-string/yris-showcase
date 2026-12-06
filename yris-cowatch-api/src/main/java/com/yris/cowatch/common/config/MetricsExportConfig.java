package com.yris.cowatch.common.config;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.statsd.StatsdMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 지표 내보내기 — StatsD(datadog 방식)로는 아래 이름만 보낸다. 부하가 실렸을 때 어디가 먼저 막히는지 가르는 지표와 같이보기가 얼마나 쓰이는지 보는 활동
 * 지표다.
 *
 * <ul>
 *   <li>커넥션 풀 다섯 개(게이지 넷과 대기 시간 초과 카운터) — RDS 지표는 DB 전체 연결 수만 알고 이 앱의 풀에서 몇 개가 기다리는지는 모른다
 *   <li>스레드 — 요청 스레드(Tomcat)와 실시간 수신·송신·채팅 방송 실행기의 사용 중·대기 줄·최대·처리 수. 실행기는 그 셋만 보낸다(태그 {@code
 *       name})
 *   <li>실시간 연결 — 열린 소켓 수, 수립·종료 결과, 업그레이드 거절, 버린 프레임, 채팅 전달 실패
 *   <li>REST 동시 처리 상한 — 처리 중 요청 수와 넘쳐서 거절한 수
 *   <li>서버 간 브리지 — 발행 대기열 길이, 발행 실패, 큐가 버린 메시지, 낸 서버에서 이 서버 내보내기까지 걸린 시간
 *   <li>싱크 부하 단계(0·1)
 *   <li>같이보기 활동 — 방 생성, 입장 결과, 열린 방 수, 방 종료 사유·결과, 강퇴 결과, 싱크 보고 원인·결과. 태그는 결과·사유처럼 정해진 값뿐이라
 *       방과 사용자가 늘어도 지표 수는 늘지 않는다
 * </ul>
 *
 * <p>JVM·HTTP 기본 지표는 dd-java-agent가 이미 보내고, 여기서 또 내보내면 사이드카 에이전트의 사용자 지표 과금 단위만 수백 개로 는다. 그 밖의
 * {@code yris.} 지표(방 복구·대조 청소·기록 보류처럼 내부 동작을 세는 것)도 막는다. 타이머는 하나가 지표 다섯 개(평균·개수·중앙값·95분위·최대)로 펼쳐져
 * 브리지 지연 하나만 둔다. 카운터는 일이 생겨야 보내져 평소엔 과금에 잡히지 않는다.
 *
 * <p>태그(service·env·instance_id)도 이 레지스트리에만 단다. {@code management.metrics.tags}는 모든 레지스트리에 붙어,
 * 오토스케일이 차원 {@code service} 하나로 찾는 CloudWatch 연결 수 게이지({@code RealtimeCloudWatchConfig})의 차원까지 바꾼다
 * — 그러면 확장 정책이 데이터를 잃는다.
 *
 * <p>내보내기 자체는 {@code management.statsd.metrics.export.enabled}가 켜는 qa·prod에서만 돈다 — 꺼져 있으면 이 커스터마이저를
 * 받을 레지스트리가 없다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MetricsExportConfig.Properties.class)
public class MetricsExportConfig {

  static final Set<String> EXPORTED_POOL_METRICS =
      Set.of(
          "hikaricp.connections.active",
          "hikaricp.connections.idle",
          "hikaricp.connections.pending",
          "hikaricp.connections.max",
          "hikaricp.connections.timeout");

  /** 요청 스레드 — {@code server.tomcat.mbeanregistry.enabled}가 켜져야 생긴다. */
  static final Set<String> EXPORTED_TOMCAT_METRICS =
      Set.of("tomcat.threads.busy", "tomcat.threads.current", "tomcat.threads.config.max");

  static final Set<String> EXPORTED_EXECUTOR_METRICS =
      Set.of("executor.active", "executor.queued", "executor.pool.max", "executor.completed");

  /**
   * 실행기 지표를 보내는 실행기(태그 {@code name}) — STOMP 수신·송신 채널 실행기 빈과 채팅 방송 실행기({@code ChatSendService}).
   */
  static final Set<String> EXPORTED_EXECUTORS =
      Set.of("clientInboundChannelExecutor", "clientOutboundChannelExecutor", "chat");

  static final Set<String> EXPORTED_APP_METRICS =
      Set.of(
          "yris.realtime.connections",
          "yris.realtime.connect",
          "yris.realtime.closed",
          "yris.realtime.upgrade.rejected",
          "yris.realtime.frames.dropped",
          "yris.realtime.chat.delivery.failed",
          "yris.web.in-flight",
          "yris.web.busy.rejected",
          "yris.bridge.publish.queue",
          "yris.bridge.publish.failed",
          "yris.bridge.dropped",
          "yris.bridge.lag",
          "yris.sync.load");

  /**
   * 같이보기 활동. 열린 방 수 게이지는 인스턴스마다 대조 주기에 같은 RDS 값을 재므로, 태스크끼리 더하지 말고 접어(max) 본다. 방 종료는 접속 상태 기능이 세서
   * 접두가 {@code yris.presence.}다.
   */
  static final Set<String> EXPORTED_ACTIVITY_METRICS =
      Set.of(
          "yris.room.created",
          "yris.room.join",
          "yris.room.kick",
          "yris.lobby.live.rooms",
          "yris.presence.room.ended",
          "yris.sync.op");

  static MeterFilter exportFilter() {
    return MeterFilter.denyUnless(MetricsExportConfig::exported);
  }

  private static boolean exported(Meter.Id id) {
    String name = id.getName();
    if (EXPORTED_EXECUTOR_METRICS.contains(name)) {
      return EXPORTED_EXECUTORS.contains(id.getTag("name"));
    }
    return EXPORTED_POOL_METRICS.contains(name)
        || EXPORTED_TOMCAT_METRICS.contains(name)
        || EXPORTED_APP_METRICS.contains(name)
        || EXPORTED_ACTIVITY_METRICS.contains(name);
  }

  @Bean
  MeterRegistryCustomizer<StatsdMeterRegistry> exportedMetricsToStatsd(Properties properties) {
    List<Tag> tags =
        properties.statsdTags().entrySet().stream()
            .map(tag -> Tag.of(tag.getKey(), tag.getValue()))
            .toList();
    return registry -> registry.config().commonTags(tags).meterFilter(exportFilter());
  }

  /**
   * StatsD 지표 설정({@code yris.metrics.*}).
   *
   * @param statsdTags StatsD로 나가는 지표에만 붙는 태그 — qa·prod 프로파일이 service·env·instance_id를 준다
   */
  @ConfigurationProperties("yris.metrics")
  record Properties(Map<String, String> statsdTags) {

    Properties {
      statsdTags = statsdTags == null ? Map.of() : Map.copyOf(statsdTags);
    }
  }
}
