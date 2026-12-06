package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.syncstate.EpisodeChanged;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.sync.service.EpisodeSequence.Next;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 받아들인 상태를 방 전원에게 방송하고 서버 안 회차 사건을 낸다.
 *
 * <p>방송은 늘 전체 상태 {@code sync.state} 하나이고, 위치는 받아들인 지금(Redis 시각) 기준으로 다시 계산해 싣는다. 방송·발행이 실패해도 상태를
 * 되돌리지 않는다 — 빠진 방송은 다음 방장 보고가 메운다(LD-5).
 */
@Slf4j(topic = "com.yris.cowatch.sync")
@Component
class SyncBroadcaster {

  static final String DOMAIN = "sync";
  static final String TYPE = "sync.state";

  /** {@code sync.change}를 남기지 않는 방송 원인 — 주기 보고와 간격 변경. */
  static final Set<String> QUIET_CAUSES = Set.of("tick", "interval");

  private final RoomEventBus events;
  private final ApplicationEventPublisher publisher;
  private final SyncProperties properties;

  SyncBroadcaster(
      RoomEventBus events, ApplicationEventPublisher publisher, SyncProperties properties) {
    this.events = events;
    this.publisher = publisher;
    this.properties = properties;
  }

  /**
   * {@code sync.state} 한 번.
   *
   * @param nowMs 위치를 계산할 지금(Redis 시각)
   * @param cause 방송 원인
   */
  void broadcast(String roomId, StoredSyncState state, long nowMs, String cause) {
    broadcast(roomId, state, nowMs, cause, null);
  }

  /**
   * 방장 보고가 낳은 {@code sync.state} 한 번.
   *
   * @param skip 그 보고의 건너뛰기({@code intro}·{@code recap}) 또는 null(SPEC-FDH-376)
   */
  void broadcast(String roomId, StoredSyncState state, long nowMs, String cause, String skip) {
    try {
      events.publish(
          roomId,
          DOMAIN,
          TYPE,
          SyncWireState.of(state, nowMs, cause, skip, properties.hostGrace().toMillis()));
    } catch (RuntimeException e) {
      log.atWarn()
          .setMessage("sync.unavailable")
          .addKeyValue("roomId", roomId)
          .addKeyValue("op", "broadcast")
          .addKeyValue("error", e.getClass().getName())
          .log();
    }
  }

  /**
   * 방송한 바뀜 한 줄 — 주기 보고·간격 변경 방송은 남기지 않는다.
   *
   * @param hostVersion 보고의 방장 버전(보고 밖은 상태의 마지막 보고 버전)
   * @param seq 보고 순번(보고 밖은 상태의 마지막 순번)
   * @param userId 보고자. 보고 밖은 null
   */
  void changed(
      String roomId, StoredSyncState state, String cause, Long hostVersion, Long seq, UUID userId) {
    if (QUIET_CAUSES.contains(cause)) {
      return;
    }
    log.atInfo()
        .setMessage("sync.change")
        .addKeyValue("roomId", roomId)
        .addKeyValue("cause", cause)
        .addKeyValue("syncVersion", state.syncVersion())
        .addKeyValue("changeVersion", state.changeVersion())
        .addKeyValue("status", state.status())
        .addKeyValue("cowatchEpisodeId", state.episode().cowatchEpisodeId())
        .addKeyValue("hostVersion", hostVersion)
        .addKeyValue("seq", seq)
        .addKeyValue("userId", userId)
        .log();
  }

  /**
   * 다음 회차로 넘어간 사건 — 방송 다음에 낸다. 끝난 회차 → 건너뛴 회차마다 완료 → 다음 회차 변경(SPEC §5.4).
   *
   * @param completed 끝난 회차
   * @param next 넘어간 회차 계산
   * @param syncVersion 받아들인 버전
   * @param atMs 받아들인 지금
   */
  void episodeChanged(String roomId, EpisodeRef completed, Next next, long syncVersion, long atMs) {
    Instant at = Instant.ofEpochMilli(atMs);
    for (EpisodeRef episode : EpisodeSequence.completed(completed, next)) {
      publisher.publishEvent(new EpisodeCompleted(roomId, episode, syncVersion, at));
    }
    publisher.publishEvent(new EpisodeChanged(roomId, next.episode().ref(), syncVersion, at));
  }

  /**
   * 종료 회차 완료 사건 — 방송 다음에 낸다. 차례대로 완료 회차마다 하나(SPEC §5.4).
   *
   * @param completed 끝난 회차와 그 뒤 건너뛴 회차·범위 끝 회차
   * @param syncVersion 받아들인 버전
   * @param atMs 받아들인 지금
   */
  void episodesCompleted(String roomId, List<EpisodeRef> completed, long syncVersion, long atMs) {
    Instant at = Instant.ofEpochMilli(atMs);
    for (EpisodeRef episode : completed) {
      publisher.publishEvent(new EpisodeCompleted(roomId, episode, syncVersion, at));
    }
  }
}
