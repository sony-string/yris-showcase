package com.yris.cowatch.presence.service;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * 빈 방·회차 완료 종료 지표({@code yris.presence.} 접두) — 이름·태그를 한 곳에 둔다. 방·사용자 ID는 태그에 싣지 않는다. 운영에는 종료
 * 결과({@code room.ended})만 StatsD로 나가고({@code MetricsExportConfig}) 나머지는 테스트·로컬에서 읽는다.
 */
@Component
public class RoomCloseMetrics {

  private static final String PREFIX = PresenceMetrics.PREFIX;

  private final MeterRegistry meters;

  public RoomCloseMetrics(MeterRegistry meters) {
    this.meters = meters;
  }

  /**
   * 종료 하나의 결과. {@code ok}는 방 상태를 지운 호출의 종료 사건에서 RDS 종료 사유로 한 번 센다 — 대체 구현 초기화는 {@code RESET}이다.
   * 나머지는 빈 방·회차 완료 처리기가 자기 사유로 센다.
   *
   * @param reason {@code EMPTY_TIMEOUT}·{@code EPISODE_COMPLETED}·{@code RESET}
   * @param result {@code ok}·{@code gone}·{@code error}, 다른 종료 경로가 먼저 끝냈으면 {@code already-ended}
   * @param botRoom 태그 {@code bot_room} — 봇이 연 방인지. {@code ok}만 종료 사건의 방 행 값이고, 방을 모르는 그 밖 결과는 거짓이다
   */
  void roomEnded(String reason, String result, boolean botRoom) {
    meters
        .counter(
            PREFIX + "room.ended",
            "reason",
            reason,
            "result",
            result,
            "bot_room",
            String.valueOf(botRoom))
        .increment();
  }

  void publishFailed() {
    meters.counter(PREFIX + "room-ended.publish.failed").increment();
  }

  void purgeFailed() {
    meters.counter(PREFIX + "room-ended.purge.failed").increment();
  }

  /**
   * 1분 대조가 맞춘 방 수.
   *
   * @param kind {@code purged}·{@code orphan-cleaned}·{@code empty-armed}·{@code grace-armed}
   */
  void reconcileFixed(String kind, int rooms) {
    meters.counter(PREFIX + "reconcile.fixed", "kind", kind).increment(rooms);
  }

  /**
   * @param result {@code matched}·{@code ignored}·{@code error}
   */
  void episodeCompleted(String result) {
    meters.counter(PREFIX + "episode-completed", "result", result).increment();
  }

  /**
   * @param event 버린 일의 사건 이름
   */
  void rejected(String event) {
    meters.counter(PREFIX + "room-close.rejected", "event", event).increment();
  }

  void timerFailed() {
    meters.counter(PREFIX + "room-created.timer.failed").increment();
  }
}
