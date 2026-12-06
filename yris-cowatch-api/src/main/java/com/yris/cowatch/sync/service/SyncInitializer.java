package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.sync.repository.SyncInitArgs;
import com.yris.cowatch.sync.repository.SyncRedisRepository;
import com.yris.cowatch.sync.repository.SyncScriptResult;
import com.yris.cowatch.sync.service.EpisodeSequence.Entry;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 동기화 초기 상태를 만든다 — 시작 회차 0:00 준비중, 방장 보고 없음(SD-5). 방송하지 않고 침묵 예약만 건다.
 *
 * <p>입력은 방 스냅샷 하나다({@link SyncRoomScope#from}). 방 생성 사건은 사건의 스냅샷을, 상태가 없는 방에 닿은 조회·보고·스윕은 방 찾기의
 * 스냅샷을 쓴다. 방 찾기는 동기화 상태 조회(읽기만)를 부르므로 서로를 끝없이 부르지 않는다.
 *
 * <p>열린 방인지는 그 스냅샷으로만 정하고, 초기화 스크립트는 방 도메인 키를 읽지 않는다(SD-20). 그 사이 끝난 방에 생긴 상태는 다음 침묵 처리의 {@code
 * sync-op}이 방 상태 없음으로 보고 지운다.
 */
@Slf4j(topic = "com.yris.cowatch.sync")
@Service
public class SyncInitializer {

  /** 초기화 결과. */
  enum Result {
    CREATED,
    EXISTS,
    /** 스냅샷이 끝난 방 — 만들지 않았다. */
    ROOM_ENDED,
    /** 방 찾기가 빈 값 — 없는 방. */
    ROOM_NOT_FOUND
  }

  private final SyncRedisRepository repository;
  private final CatalogClient catalog;
  private final RoomAccess rooms;
  private final SyncScriptRunner scripts;
  private final SyncMetrics metrics;
  private final SyncProperties properties;

  SyncInitializer(
      SyncRedisRepository repository,
      CatalogClient catalog,
      RoomAccess rooms,
      SyncScriptRunner scripts,
      SyncMetrics metrics,
      SyncProperties properties) {
    this.repository = repository;
    this.catalog = catalog;
    this.rooms = rooms;
    this.scripts = scripts;
    this.metrics = metrics;
    this.properties = properties;
  }

  /**
   * 방 스냅샷으로 초기화한다.
   *
   * @param trigger 지표·로그 태그 — room-created·rest·report·sweep
   */
  Result initFrom(RoomSnapshot room, String trigger) {
    SyncRoomScope scope = SyncRoomScope.from(room);
    if (!scope.live()) {
      record(scope.roomId(), trigger, Result.ROOM_ENDED);
      return Result.ROOM_ENDED;
    }
    Optional<SupportedTitle> title = catalog.findSupportedTitle(scope.cowatchTitleId());
    Entry start = EpisodeSequence.entry(title, scope.provider(), scope.startCowatchEpisodeId());
    SyncScriptResult script =
        repository.init(
            new SyncInitArgs(
                scope.roomId(),
                scope.cowatchTitleId(),
                scope.endCowatchEpisodeId(),
                scripts.episodeJson(start.ref()),
                start.videoId(),
                start.runtimeMs(),
                EpisodeSequence.isFinal(
                    title, scope.provider(), start.ref(), scope.endCowatchEpisodeId()),
                properties.interval().idle().toMillis(),
                properties.silence().recheck().toMillis(),
                scope.provider()));
    Result result =
        switch (script.code()) {
          case CREATED -> Result.CREATED;
          case EXISTS -> Result.EXISTS;
          default ->
              throw new IllegalStateException("unexpected sync-init result: " + script.code());
        };
    record(scope.roomId(), trigger, result);
    return result;
  }

  /**
   * 방 찾기의 스냅샷으로 초기화한다 — 상태가 없는 방에 조회·보고·스윕이 닿았을 때.
   *
   * @param trigger 지표·로그 태그 — rest·report·sweep
   */
  Result initFound(String roomId, String trigger) {
    Optional<RoomSnapshot> room = rooms.find(roomId);
    if (room.isEmpty()) {
      record(roomId, trigger, Result.ROOM_NOT_FOUND);
      return Result.ROOM_NOT_FOUND;
    }
    return initFrom(room.get(), trigger);
  }

  /** 초기화 실패 — 지표만. 로그는 부른 쪽이 남긴다. */
  void failed(String trigger) {
    metrics.init(trigger, "failed");
  }

  private void record(String roomId, String trigger, Result result) {
    String tag =
        switch (result) {
          case CREATED -> "created";
          case EXISTS -> "exists";
          default -> "room-ended";
        };
    metrics.init(trigger, tag);
    log.atInfo()
        .setMessage("sync.init")
        .addKeyValue("roomId", roomId)
        .addKeyValue("trigger", trigger)
        .addKeyValue("result", tag)
        .log();
  }
}
