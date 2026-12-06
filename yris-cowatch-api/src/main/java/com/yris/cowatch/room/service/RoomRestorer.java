package com.yris.cowatch.room.service;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.room.entity.RoomParticipation;
import com.yris.cowatch.room.repository.RoomParticipationRepository;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRow;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.repository.RoomState;
import com.yris.cowatch.room.repository.RoomSummary;
import com.yris.cowatch.schedule.service.ScheduleRoomLinker;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Redis에서 빠진 열린 방을 RDS로 방 단위 복구한다.
 *
 * <p>방이 있다는 정본은 RDS의 열린 방 행이다. 복구는 방 행과 참여 행에서 상태·참여자·강퇴·입장 순서·요약·필터 집합·작품 집계를 "없을 때만" 쓴다 — 여러 요청이
 * 겹쳐도 스크립트가 한 번만 쓴다. 방장·버전은 RDS 값을 그대로 쓴다(방장 쓰기가 RDS 먼저라 최신이다). 요약의 편성 시작 시각은 편성 표에서 이 방이 지금 이어진
 * 편성으로 다시 읽는다.
 *
 * <p>되살린 뒤 RDS를 다시 읽는다. 방 행을 읽은 뒤 스크립트 전에 방이 끝났거나 방장이 바뀌었으면, 끝났으면 종료 스크립트를, 버전이 올라갔으면 그 (방장, 버전)으로
 * 교체 스크립트를 돌려 Redis를 RDS에 맞춘다. 요청 경로에서 방을 끝내는 일은 없다 — 이미 RDS에서 끝난 방을 Redis에서 지울 뿐이다.
 */
@Service
public class RoomRestorer {

  private final RoomParticipationRepository participations;
  private final RoomRowRepository rows;
  private final RoomRedisRepository redis;
  private final CatalogClient catalog;
  private final SyncStateProvider syncStates;
  private final MeterRegistry meters;
  private final ScheduleRoomLinker schedules;

  public RoomRestorer(
      RoomParticipationRepository participations,
      RoomRowRepository rows,
      RoomRedisRepository redis,
      CatalogClient catalog,
      SyncStateProvider syncStates,
      MeterRegistry meters,
      ScheduleRoomLinker schedules) {
    this.participations = participations;
    this.rows = rows;
    this.redis = redis;
    this.catalog = catalog;
    this.syncStates = syncStates;
    this.meters = meters;
    this.schedules = schedules;
  }

  /**
   * 열린 방 행으로 Redis를 되살린다.
   *
   * @param row 방금 읽은 RDS 방 행(열린 방)
   * @param trigger 복구를 부른 경로 — 지표 태그
   * @return 스크립트 결과 — 이 호출이 되살렸는지, 방 상태가 이미 있었는지
   */
  public RestoreResult restore(RoomRow row, String trigger) {
    String roomId = RoomIds.of(row.roomUid());
    List<UUID> members = new ArrayList<>();
    List<UUID> kicked = new ArrayList<>();
    Map<UUID, Long> joinOrder = new LinkedHashMap<>();
    for (RoomParticipation participation : participations.findByRoomId(row.id())) {
      if (participation.isKicked()) {
        kicked.add(participation.getUserUid());
      } else {
        members.add(participation.getUserUid());
        joinOrder.put(participation.getUserUid(), participation.getJoinedAt().toEpochMilli());
      }
    }

    Optional<SupportedTitle> title = catalog.findSupportedTitle(row.cowatchTitleId());
    EpisodeRange range =
        TitleEpisodes.range(title, row.startCowatchEpisodeId(), row.endCowatchEpisodeId());
    EpisodeRef nowEpisode =
        syncStates
            .current(roomId)
            .map(SyncState::episode)
            .map(e -> TitleEpisodes.ref(title, e.cowatchEpisodeId()))
            .orElse(range.start());
    RoomSummary summary =
        new RoomSummary(
            roomId,
            row.title(),
            row.visibility(),
            TitleEpisodes.summaryAnime(row.cowatchTitleId(), title),
            range,
            nowEpisode,
            row.hostUid(),
            row.createdAt(),
            row.createdBySystem(),
            schedules.scheduledStartsAt(row.roomUid()).orElse(null),
            row.provider());
    RoomState state =
        new RoomState(
            roomId,
            RoomStatus.LIVE,
            row.visibility(),
            row.title(),
            row.cowatchTitleId(),
            row.startCowatchEpisodeId(),
            row.endCowatchEpisodeId(),
            row.hostUid(),
            row.hostVersion(),
            row.createdAt().toEpochMilli(),
            0,
            row.provider());

    // 비번방만 해시를 따로 읽는다 — 방 행 값(RoomRow)에는 해시를 싣지 않아 조립·로그 쪽으로 새지 않게 한다.
    String joinCodeHash =
        row.visibility() == RoomVisibility.PRIVATE
            ? rows.joinCodeHash(row.roomUid())
                .orElseThrow(() -> new IllegalStateException("비번방 행에 입장 코드 해시가 없습니다"))
            : null;
    if (!redis.restore(state, summary, members, kicked, joinOrder, joinCodeHash)) {
      return RestoreResult.SKIPPED;
    }
    meters.counter("yris.room.restored", "trigger", trigger).increment();
    rows.find(row.roomUid()).ifPresent(latest -> reconcile(roomId, row, latest));
    return RestoreResult.RESTORED;
  }

  private void reconcile(String roomId, RoomRow written, RoomRow latest) {
    if (!latest.isLive()) {
      redis.end(roomId, latest.cowatchTitleId(), latest.visibility());
    } else if (latest.hostVersion() > written.hostVersion()) {
      redis.changeHost(roomId, latest.hostUid(), latest.hostVersion());
    }
  }
}
