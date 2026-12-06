package com.yris.cowatch.presence.service;

import com.yris.cowatch.presence.repository.TimerKind;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * 접속 상태 지표({@code yris.presence.} 접두) — 이름·태그를 한 곳에 둔다. 사용자·연결 ID는 태그에 싣지 않는다. 운영 반출 경로는 없어
 * 테스트·로컬·부하 시험에서 읽는다.
 */
@Component
public class PresenceMetrics {

  static final String PREFIX = "yris.presence.";

  private final MeterRegistry meters;

  public PresenceMetrics(MeterRegistry meters) {
    this.meters = meters;
  }

  MeterRegistry registry() {
    return meters;
  }

  /**
   * @param op {@code add}·{@code remove}
   * @param transientFailure 순간 장애인지
   */
  void hookFailed(String op, boolean transientFailure) {
    meters
        .counter(PREFIX + "hook.failed", "op", op, "kind", transientFailure ? "transient" : "other")
        .increment();
  }

  void retryOverflow() {
    meters.counter(PREFIX + "retry.overflow").increment();
  }

  /**
   * @param result claim·처리기 결과 소문자
   */
  void timerFired(TimerKind type, String result) {
    meters.counter(PREFIX + "timer.fired", "type", type.tag(), "result", result).increment();
  }

  /**
   * 방장 유예를 새로 걸었다 — 유예를 거는 모든 경로가 센다.
   *
   * @param createdRoom 방을 만들 때 건 유예인지 — 태그 {@code cause} = {@code created}, 그 밖은 {@code absent}
   * @param count 건 유예 수
   */
  void graceStarted(boolean createdRoom, int count) {
    if (count > 0) {
      meters.counter(PREFIX + "grace.started", "cause", cause(createdRoom)).increment(count);
    }
  }

  /**
   * 유예가 끝났다.
   *
   * @param result {@code delegated}·{@code held}·{@code host-back}·{@code empty}·{@code ended}
   * @param createdRoom 방을 만들 때 건 유예인지 — 그 유예의 {@code host-back}은 복귀가 아니라 방장의 첫 입장이다
   */
  void graceOutcome(String result, boolean createdRoom) {
    meters
        .counter(PREFIX + "grace.outcome", "result", result, "cause", cause(createdRoom))
        .increment();
  }

  private static String cause(boolean createdRoom) {
    return createdRoom ? "created" : "absent";
  }

  void deadInstanceCleaned(int pairs) {
    meters.counter(PREFIX + "dead-instance.cleaned").increment(pairs);
  }

  /** 1분 대조가 주인 없는 쌍을 지운 수 — 빈 방·회차 완료 종료가 센다. */
  public void orphanCleaned(int pairs) {
    meters.counter(PREFIX + "orphan.cleaned").increment(pairs);
  }

  /**
   * @param trigger {@code missing}·{@code resync}
   */
  void rebuild(String trigger) {
    meters.counter(PREFIX + "rebuild", "trigger", trigger).increment();
  }

  void viewerCountPublished() {
    meters.counter(PREFIX + "viewer-count.published").increment();
  }

  /**
   * @param reason {@code stale-version}·{@code absent}·{@code rejected}
   */
  void viewerCountDropped(String reason) {
    meters.counter(PREFIX + "viewer-count.dropped", "reason", reason).increment();
  }

  /**
   * 방 이벤트 발행이나 로비 갱신이 예외로 끝났다.
   *
   * @param target {@code bus}·{@code lobby}
   */
  void viewerCountFailed(String target) {
    meters.counter(PREFIX + "viewer-count.failed", "target", target).increment();
  }

  /** 발행 요청 시각부터 발행까지 — 감지부터 반영까지의 서버 몫. */
  void viewerCountDelay(Duration delay) {
    Timer.builder(PREFIX + "viewer-count.delay").register(meters).record(delay);
  }

  /**
   * 위임 처리 한 번의 결과.
   *
   * @param result {@code delegated}·{@code no-candidate}·{@code host-back}·{@code ended}·{@code
   *     retry}
   */
  void handover(String result) {
    meters.counter(PREFIX + "handover", "result", result).increment();
  }

  /** 위임 순간 부재 방장이 접속해 있었다 — 방장 유예가 복귀를 놓친 수. */
  void handoverPreviousHostConnected() {
    meters.counter(PREFIX + "handover.previous-host-connected").increment();
  }

  /**
   * 방장 변경 사건 하나의 방송 결과.
   *
   * @param result {@code sent}·{@code duplicate}·{@code stale}·{@code room-absent}·{@code
   *     failed}·{@code rejected}
   */
  void hostChangedBroadcast(String result) {
    meters.counter(PREFIX + "host-changed.broadcast", "result", result).increment();
  }

  /** 스냅샷에 실은 참여자 수 분포. */
  void snapshotMembers(int size) {
    DistributionSummary.builder(PREFIX + "snapshot.members").register(meters).record(size);
  }
}
