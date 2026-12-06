package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 부하 단계 판정(SPEC §5.7, LD-13). 표시 이름의 {@code #n}은 SPEC §4 케이스 번호다. */
class SyncLoadMonitorTest {

  static SyncProperties properties() {
    return new SyncProperties(
        new SyncProperties.Interval(
            Duration.ofSeconds(5),
            Duration.ofSeconds(30),
            Duration.ofSeconds(2),
            Duration.ofSeconds(10),
            3),
        new SyncProperties.Silence(Duration.ofSeconds(60)),
        new SyncProperties.Load(1_000, 100),
        Duration.ofSeconds(60),
        new SyncProperties.Sweep(Duration.ofSeconds(1), 100),
        Duration.ofSeconds(5),
        new SyncProperties.HostChanged(1000),
        new SyncProperties.Scheduling(false));
  }

  @Test
  @DisplayName(
      "#138 표본 차례 게이지 없음·999·1,000·500·101·100 → 꺼짐·꺼짐·켜짐·켜짐·켜짐·꺼짐, 지표 yris.sync.load = 단계(0·1)")
  void hysteresis() {
    MeterRegistry meters = new SimpleMeterRegistry();
    SyncLoadMonitor monitor = new SyncLoadMonitor(meters, properties());
    List<Boolean> stages = new ArrayList<>();
    List<Double> gauges = new ArrayList<>();

    monitor.sample();
    stages.add(monitor.loaded());
    gauges.add(meters.find("yris.sync.load").gauge().value());
    AtomicLong queue = new AtomicLong();
    Gauge.builder(SyncLoadMonitor.QUEUE_GAUGE, queue, AtomicLong::get).register(meters);
    for (long value : List.of(999L, 1_000L, 500L, 101L, 100L)) {
      queue.set(value);
      monitor.sample();
      stages.add(monitor.loaded());
      gauges.add(meters.find("yris.sync.load").gauge().value());
    }

    assertThat(stages).containsExactly(false, false, true, true, true, false);
    assertThat(gauges).containsExactly(0.0, 0.0, 1.0, 1.0, 1.0, 0.0);
  }
}
