package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.room.service.RoomLifecycle;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 빈 방 처리기 — 빈 채로 마감이 지난 방을 {@code EMPTY_TIMEOUT}으로 끝낸다. 방 처리 잠금 안 스윕 스레드에서 불린다.
 *
 * <p>종료 성공은 방 종료 사건을 받은 종료 리스너가 기록한다. 여기서는 방 상태를 지운 것이 다른 호출이었을 때 이미 끝남으로만 센다.
 *
 * <p>끝내기는 한 번만 부르고 기다리거나 다시 하지 않는다 — 실패하면 스윕이 원소를 미뤄 다음에 다시 부른다. 종료 알림·키 청소는 종료 사건을 받은 종료 실행기가 하므로
 * 여기서 걸리는 시간은 끝내기 한 번이다. 방이 이미 없으면 남은 접속 상태 키를 지운다.
 */
@Slf4j
@Component
public class EmptyRoomCloser implements EmptyRoomHandler {

  static final String REASON = "EMPTY_TIMEOUT";

  private final RoomLifecycle lifecycle;
  private final PresenceRedisRepository repository;
  private final RoomCloseMetrics metrics;

  public EmptyRoomCloser(
      RoomLifecycle lifecycle, PresenceRedisRepository repository, RoomCloseMetrics metrics) {
    this.lifecycle = lifecycle;
    this.repository = repository;
    this.metrics = metrics;
  }

  @Override
  public EmptyRoomOutcome onEmptyExpired(String roomId) {
    boolean endedNow;
    try {
      endedNow = lifecycle.end(roomId, REASON);
    } catch (RoomAccessException e) {
      if (e.errorCode() == RoomErrorCode.ROOM_NOT_FOUND) {
        return roomGone(roomId);
      }
      return retry(roomId, e);
    } catch (RuntimeException e) {
      return retry(roomId, e);
    }
    if (!endedNow) {
      // 방 상태를 지운 것은 다른 호출이다 — 종료는 그 호출의 사건으로 기록됐다.
      metrics.roomEnded(REASON, "already-ended", false);
      log.atDebug().setMessage("room.close.already-ended").addKeyValue("roomId", roomId).log();
    }
    return EmptyRoomOutcome.ENDED;
  }

  /** 방 행이 없다 — 남은 접속 상태 키를 지운다. 지우지 못하면 다시 한다. */
  private EmptyRoomOutcome roomGone(String roomId) {
    try {
      repository.purgeRoom(roomId);
    } catch (RuntimeException e) {
      return retry(roomId, e);
    }
    metrics.roomEnded(REASON, "gone", false);
    return EmptyRoomOutcome.ROOM_GONE;
  }

  private EmptyRoomOutcome retry(String roomId, RuntimeException e) {
    metrics.roomEnded(REASON, "error", false);
    log.atWarn()
        .setMessage("room.close.failed")
        .addKeyValue("roomId", roomId)
        .addKeyValue("reason", REASON)
        .addKeyValue("error", e.getClass().getName())
        .log();
    return EmptyRoomOutcome.RETRY;
  }
}
