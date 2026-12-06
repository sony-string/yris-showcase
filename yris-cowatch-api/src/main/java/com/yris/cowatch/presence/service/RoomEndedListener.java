package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.PurgeResult;
import com.yris.cowatch.room.service.RoomQueryService;
import java.time.Clock;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 방 종료 뒤처리 — 종료 사건을 종료 실행기로 넘겨, 종료 알림을 한 번 내고 그 방의 접속 상태 키를 지운다.
 *
 * <p>종료 성공 기록(INFO {@code room.close}·{@code room.ended{RDS 사유, ok}})도 여기 한 곳에서 남긴다. 이번 호출이 방 상태를
 * 지운 사건에서만, 넘기기 전 발행 스레드에서 남긴다 — 실행기가 일을 받지 못해도 빠지지 않고, 어느 호출처가 끝냈든 한 방에 한 건이다.
 *
 * <p>먼저 방의 RDS 상태를 다시 읽는다. 열린 방이면(대체 구현 초기화로 같은 ID가 되살아났다) 아무것도 하지 않는다 — 되살아난 방의 구독과 키를 거두지 않게. 읽지
 * 못하면 끝난 방으로 보고 그대로 한다.
 *
 * <p>종료 알림 봉투는 여기서 한 번 만든다 — 모든 서버가 같은 {@code eventId}로 방송한다. 발행이 실패해도 다시 내지 않고 키 청소는 한다. 빠진 알림은 각
 * 서버의 세션 감사가 구독을 거두며 개인 큐로 알리고, 남은 키는 1분 대조가 지운다. 같은 방의 사건을 다시 받으면(로비 대조의 재호출) 새 {@code eventId}로
 * 같은 일을 한다.
 */
@Slf4j
@Component
public class RoomEndedListener {

  static final String EVENT = "RoomEnded";

  private final RoomCloseExecutor executor;
  private final RoomQueryService rooms;
  private final ControlPublisher control;
  private final PresenceRedisRepository repository;
  private final RoomCloseMetrics metrics;
  private final Clock clock;

  public RoomEndedListener(
      RoomCloseExecutor executor,
      RoomQueryService rooms,
      ControlPublisher control,
      PresenceRedisRepository repository,
      RoomCloseMetrics metrics,
      Clock clock) {
    this.executor = executor;
    this.rooms = rooms;
    this.control = control;
    this.repository = repository;
    this.metrics = metrics;
    this.clock = clock;
  }

  @EventListener
  void onRoomEnded(RoomEnded ended) {
    if (ended.endedNow()) {
      metrics.roomEnded(ended.reason(), "ok", ended.createdBySystem());
      log.atInfo()
          .setMessage("room.close")
          .addKeyValue("roomId", ended.roomId())
          .addKeyValue("reason", ended.reason())
          .log();
    }
    executor.submit(EVENT, ended.roomId(), () -> close(ended));
  }

  /** 종료 실행기에서 돈다. */
  void close(RoomEnded ended) {
    String roomId = ended.roomId();
    if (live(roomId)) {
      log.atDebug()
          .setMessage("room.close.skipped")
          .addKeyValue("roomId", roomId)
          .addKeyValue("cause", "live")
          .log();
      return;
    }
    RoomEndedEnvelope envelope =
        new RoomEndedEnvelope(
            EventEnvelope.newEventId(clock.instant()), roomId, ended.at(), ended.reason());
    try {
      control.publishEnd(roomId, envelope);
    } catch (RuntimeException e) {
      metrics.publishFailed();
      log.atError()
          .setMessage("room.close.publish.failed")
          .addKeyValue("roomId", roomId)
          .setCause(e)
          .log();
    }
    purge(roomId);
  }

  /** RDS에서 아직 열린 방인지 — 읽지 못하면 끝난 방으로 본다. */
  private boolean live(String roomId) {
    try {
      return rooms.findStatuses(List.of(roomId)).stream()
          .anyMatch(status -> "LIVE".equals(status.status()));
    } catch (RuntimeException e) {
      log.atWarn()
          .setMessage("room.close.recheck.failed")
          .addKeyValue("roomId", roomId)
          .addKeyValue("error", e.getClass().getName())
          .log();
      return false;
    }
  }

  private void purge(String roomId) {
    try {
      if (repository.purgeRoom(roomId) == PurgeResult.SKIPPED) {
        log.atDebug().setMessage("room.close.purge.skipped").addKeyValue("roomId", roomId).log();
      }
    } catch (RuntimeException e) {
      metrics.purgeFailed();
      log.atError()
          .setMessage("room.close.purge.failed")
          .addKeyValue("roomId", roomId)
          .setCause(e)
          .log();
    }
  }
}
