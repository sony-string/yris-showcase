package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 새 방 — 생성 요청 스레드에서 동기로 빈 방·방장 유예 원소를 사건 시각 + 60초로 건다. 응답 전에 끝나 첫 구독보다 앞선다.
 *
 * <p>방장도 아직 연결이 없어 유예가 함께 걸린다 — 다른 참여자가 먼저 들어와 빈 방 원소가 지워져도 방장 부재가 남지 않게 하려는 것이다. 이 유예는 방을 만들 때 건
 * 것이라고 적어, 방장의 첫 입장이 유예 복귀로 세어지지 않게 한다(지표 {@code cause=created}). 걸지 못하면 ERROR와 지표만 남기고 삼킨다(생성은
 * 성공으로 둔다). 1분 대조가 그 방의 원소를 건다.
 */
@Slf4j
@Component
public class RoomTimerListener {

  private final PresenceRedisRepository repository;
  private final RoomCloseMetrics metrics;
  private final PresenceMetrics presenceMetrics;

  public RoomTimerListener(
      PresenceRedisRepository repository,
      RoomCloseMetrics metrics,
      PresenceMetrics presenceMetrics) {
    this.repository = repository;
    this.metrics = metrics;
    this.presenceMetrics = presenceMetrics;
  }

  @EventListener
  void onRoomCreated(RoomCreated created) {
    String roomId = created.room().roomId();
    try {
      presenceMetrics.graceStarted(
          true, repository.ensureTimersForCreatedRoom(roomId, created.at()).graceStarted() ? 1 : 0);
    } catch (RuntimeException e) {
      metrics.timerFailed();
      log.atError()
          .setMessage("room.created.timer.failed")
          .addKeyValue("roomId", roomId)
          .setCause(e)
          .log();
    }
  }
}
