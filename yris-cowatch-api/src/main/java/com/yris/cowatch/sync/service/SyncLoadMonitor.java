package com.yris.cowatch.sync.service;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Collection;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 부하 단계(SPEC §5.7, LD-13) — 서버마다 따로다. 스윕 틱마다 브리지 발행 대기열 게이지를 읽어 단계를 정하고, 보고·교체 스크립트가 그 단계로 보고 간격을
 * 계산한다.
 *
 * <p>게이지는 브리지(FDH-267)의 것이고 이름만 빌린다 — 그 코드를 가져오지 않는다. 게이지가 없으면({@code stub}) 0으로 본다. 꺼짐에서 {@code
 * load.enter} 이상이면 켜고, 켜짐에서 {@code load.exit} 이하이면 끈다. 단계가 바뀌는 순간 방송하지 않는다 — 방마다 다음 보고·교체부터 새 단계로
 * 계산한다.
 */
@Slf4j(topic = "com.yris.cowatch.sync")
@Component
public class SyncLoadMonitor {

  /** 브리지 발행 대기열 길이 게이지(FDH-267 지표 표). */
  static final String QUEUE_GAUGE = "yris.bridge.publish.queue";

  private final MeterRegistry meters;
  private final SyncProperties properties;
  private volatile boolean loaded;

  SyncLoadMonitor(MeterRegistry meters, SyncProperties properties) {
    this.meters = meters;
    this.properties = properties;
    Gauge.builder("yris.sync.load", this, monitor -> monitor.loaded ? 1 : 0).register(meters);
  }

  /** 지금 단계 — 보고·교체 스크립트 인자. */
  boolean loaded() {
    return loaded;
  }

  /** 게이지를 한 번 읽어 단계를 정한다 — 스윕 틱 시작에 부른다. */
  void sample() {
    double queue = queue();
    boolean before = loaded;
    boolean after = before ? queue > properties.load().exit() : queue >= properties.load().enter();
    if (after == before) {
      return;
    }
    loaded = after;
    log.atInfo()
        .setMessage("sync.load")
        .addKeyValue("stage", after ? 1 : 0)
        .addKeyValue("queue", (long) queue)
        .log();
  }

  private double queue() {
    Collection<Gauge> gauges = meters.find(QUEUE_GAUGE).gauges();
    double total = 0;
    for (Gauge gauge : gauges) {
      double value = gauge.value();
      if (!Double.isNaN(value)) {
        total += value;
      }
    }
    return total;
  }
}
