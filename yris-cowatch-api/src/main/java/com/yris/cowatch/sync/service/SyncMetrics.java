package com.yris.cowatch.sync.service;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import org.springframework.stereotype.Component;

/** 동기화 지표 — 이름·태그는 SPEC codegen-notes. 방·사용자 ID는 태그에 싣지 않는다. */
@Component
public class SyncMetrics {

  private final MeterRegistry meters;
  private final Timer sweepDuration;

  public SyncMetrics(MeterRegistry meters) {
    this.meters = meters;
    this.sweepDuration = Timer.builder("yris.sync.sweep.duration").register(meters);
  }

  /**
   * @param type 보고 {@code cause}(형식 위반이면 {@code unknown})
   * @param result accepted·stored·dropped·unavailable·error
   */
  void op(String type, String result) {
    meters.counter("yris.sync.op", "type", type, "result", result).increment();
  }

  /**
   * @param reason
   *     invalid-request·not-host·stale·episode-mismatch·not-next-episode·completed·room-ended·room-not-found
   */
  void rejected(String reason) {
    meters.counter("yris.sync.rejected", "reason", reason).increment();
  }

  /**
   * @param type silence·legacy
   * @param result ok·skipped·gone·no-state·postponed·cleaned·error(legacy는 cleaned만)
   */
  void timer(String type, String result) {
    timer(type, result, 1);
  }

  void timer(String type, String result, double amount) {
    meters.counter("yris.sync.timer", "type", type, "result", result).increment(amount);
  }

  /**
   * @param trigger room-created·rest·report·sweep
   * @param result created·exists·room-ended·failed
   */
  void init(String trigger, String result) {
    meters.counter("yris.sync.init", "trigger", trigger, "result", result).increment();
  }

  /**
   * @param type host-changed·room-ended
   * @param result ok·unchanged·rejected·error
   */
  void event(String type, String result) {
    meters.counter("yris.sync.event", "type", type, "result", result).increment();
  }

  void sweepDuration(Duration duration) {
    sweepDuration.record(duration);
  }
}
