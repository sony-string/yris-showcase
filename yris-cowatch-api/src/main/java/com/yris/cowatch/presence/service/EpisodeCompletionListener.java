package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.presence.config.RoomCloseProperties;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 회차 완료 종료 — 회차 완료 사건을 종료 실행기로 넘겨, 방의 마지막 회차가 끝났으면 {@code EPISODE_COMPLETED}로 끝낸다.
 *
 * <p>열린 방이고 끝난 회차가 방 회차 범위의 끝 회차와 같을 때만 끝낸다. 비교는 같이보기 회차 ID로만 한다 — 동기화 버전·시즌·화 번호는 쓰지 않는다(작품이 지원
 * 목록에서 빠져 화 번호를 모르는 방도 끝난다). 없는 방·끝난 방·다른 회차는 DEBUG만 남긴다. 같은 완료가 두 번 오거나 두 출처가 함께 보내도, 뒤의 것은 끝난 방을
 * 읽거나 조건부 종료가 한 번만 반영돼 결과가 같다.
 *
 * <p>방 조회나 끝내기가 방 없음 밖의 예외로 실패하면 설정한 간격(기본 0.2초·1초·3초)을 두고 조회부터 다시 한다. 기다림은 종료 실행기 스레드에서 잔다. 모두
 * 실패하면 ERROR를 남기고 포기한다. RDS를 끝내기 전에 실패했으면 방은 열린 채로 남아 빈 방 규칙이 끝내고, RDS를 끝낸 뒤 Redis에서 실패했으면 로비 대조가
 * 끝난 방 청소로 마무리한다. 종료 성공은 어느 쪽이든 방 상태를 지운 호출의 종료 사건으로 한 번 기록된다.
 */
@Slf4j
@Component
public class EpisodeCompletionListener {

  static final String EVENT = "EpisodeCompleted";
  static final String REASON = "EPISODE_COMPLETED";

  private final RoomCloseExecutor executor;
  private final RoomAccess rooms;
  private final RoomLifecycle lifecycle;
  private final RoomCloseMetrics metrics;
  private final List<Duration> retryDelays;

  public EpisodeCompletionListener(
      RoomCloseExecutor executor,
      RoomAccess rooms,
      RoomLifecycle lifecycle,
      RoomCloseMetrics metrics,
      RoomCloseProperties properties) {
    this.executor = executor;
    this.rooms = rooms;
    this.lifecycle = lifecycle;
    this.metrics = metrics;
    this.retryDelays = List.copyOf(properties.episodeCompleted().retryDelays());
  }

  @EventListener
  void onEpisodeCompleted(EpisodeCompleted completed) {
    if (completed.roomId() == null || completed.episode() == null) {
      metrics.episodeCompleted("ignored");
      log.atWarn()
          .setMessage("room.close.episode.invalid")
          .addKeyValue("roomId", completed.roomId())
          .addKeyValue("episodeMissing", completed.episode() == null)
          .log();
      return;
    }
    executor.submit(EVENT, completed.roomId(), () -> complete(completed));
  }

  /** 종료 실행기에서 돈다 — 방 없음 밖의 예외면 간격을 두고 처음부터 다시 한다. */
  void complete(EpisodeCompleted completed) {
    for (int attempt = 0; ; attempt++) {
      try {
        decide(completed);
        return;
      } catch (RuntimeException e) {
        if (attempt >= retryDelays.size()) {
          giveUp(completed, e);
          return;
        }
        if (!sleep(retryDelays.get(attempt))) {
          return;
        }
      }
    }
  }

  private void decide(EpisodeCompleted completed) {
    String roomId = completed.roomId();
    Optional<RoomSnapshot> room = rooms.find(roomId);
    if (room.isEmpty() || room.get().status() != RoomStatus.LIVE) {
      ignored(roomId, room.isEmpty() ? "gone" : "ended");
      return;
    }
    long last = room.get().episodeRange().end().cowatchEpisodeId();
    if (completed.episode().cowatchEpisodeId() != last) {
      ignored(roomId, "not-last-episode");
      return;
    }
    boolean endedNow;
    try {
      endedNow = lifecycle.end(roomId, REASON);
    } catch (RoomAccessException e) {
      if (e.errorCode() != RoomErrorCode.ROOM_NOT_FOUND) {
        throw e;
      }
      metrics.roomEnded(REASON, "gone", false);
      ignored(roomId, "gone");
      return;
    }
    if (!endedNow) {
      // 방 상태를 지운 것은 다른 호출(다른 출처의 완료·빈 방)이다 — 종료는 그 호출의 사건으로 기록됐다.
      metrics.roomEnded(REASON, "already-ended", false);
      ignored(roomId, "already-ended");
      return;
    }
    // 종료 성공(사유는 RDS에 남은 첫 종료 사유)은 종료 리스너가 사건으로 기록한다.
    metrics.episodeCompleted("matched");
  }

  private void ignored(String roomId, String cause) {
    metrics.episodeCompleted("ignored");
    log.atDebug()
        .setMessage("room.close.episode.ignored")
        .addKeyValue("roomId", roomId)
        .addKeyValue("cause", cause)
        .log();
  }

  private void giveUp(EpisodeCompleted completed, RuntimeException e) {
    metrics.episodeCompleted("error");
    metrics.roomEnded(REASON, "error", false);
    log.atError()
        .setMessage("room.close.episode.failed")
        .addKeyValue("roomId", completed.roomId())
        .addKeyValue("attempts", retryDelays.size() + 1)
        .setCause(e)
        .log();
  }

  /**
   * @return 다 잤으면 true, 인터럽트(실행기 종료)면 false
   */
  private static boolean sleep(Duration delay) {
    try {
      Thread.sleep(delay);
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }
}
