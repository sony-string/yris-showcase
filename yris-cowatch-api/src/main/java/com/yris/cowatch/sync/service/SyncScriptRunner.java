package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.realtime.TransientFailures;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.sync.dto.interdomain.command.SyncOperationCommand;
import com.yris.cowatch.sync.repository.DueTimer;
import com.yris.cowatch.sync.repository.SyncOpArgs;
import com.yris.cowatch.sync.repository.SyncReadResult;
import com.yris.cowatch.sync.repository.SyncRedisRepository;
import com.yris.cowatch.sync.repository.SyncScriptCode;
import com.yris.cowatch.sync.repository.SyncScriptResult;
import com.yris.cowatch.sync.service.EpisodeSequence.Next;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code sync-op}을 부르는 자리 — 보고·침묵·교체가 같이 쓴다. 보고 간격·다시 잡는 간격은 설정값, 부하 단계는 {@link SyncLoadMonitor}의
 * 지금 값이다.
 *
 * <ul>
 *   <li>모호한 결과(SPEC §8): 스크립트가 순간 장애로 끝나면 상태를 한 번 다시 읽어, 부른 쪽 판정이 낸 코드·사유(그 변경이 들어갔으면 스크립트가 돌려줬을
 *       코드와 방송 원인)로 돌려준다. 다시 읽기도 실패하거나 들어가지 않았으면 원래 예외를 그대로 던진다
 *   <li>방 상태 복구(SPEC §5.3 {@code RESTORE_NEEDED}): 스크립트가 방 도메인 방 상태 hash를 못 찾으면 방 찾기로 되살리고, 끝난 방·없는
 *       방이면 동기화 키를 지운다
 * </ul>
 */
@Slf4j(topic = "com.yris.cowatch.sync")
@Component
class SyncScriptRunner {

  /**
   * 모호한 결과를 다시 읽어 정한 판정 — 스크립트가 돌려줬을 코드와 사유.
   *
   * @param code 코드
   * @param detail {@code DROPPED}의 사유 또는 방송 코드의 방송 원인. 아니면 null
   */
  record Verdict(SyncScriptCode code, String detail) {

    static Verdict of(SyncScriptCode code) {
      return new Verdict(code, null);
    }
  }

  /** 방 찾기 결과. */
  enum Restore {
    /** 열린 방 — 방 상태가 되살아났으니 한 번 다시 한다. */
    RETRY,
    /** 끝난 방 — 동기화 키를 지웠다. */
    ENDED,
    /** 없는 방 — 동기화 키를 지웠다. */
    GONE
  }

  private final SyncRedisRepository repository;
  private final RoomAccess rooms;
  private final SyncProperties properties;
  private final SyncLoadMonitor load;
  private final JsonMapper json;

  SyncScriptRunner(
      SyncRedisRepository repository,
      RoomAccess rooms,
      SyncProperties properties,
      SyncLoadMonitor load,
      JsonMapper json) {
    this.repository = repository;
    this.rooms = rooms;
    this.properties = properties;
    this.load = load;
    this.json = json;
  }

  /**
   * 보고 인자.
   *
   * @param nextEpisodeJson {@code cause} {@code episode}의 다음 회차 JSON. 아니면 null
   */
  SyncOpArgs report(SyncOperationCommand command, String nextEpisodeJson) {
    return new SyncOpArgs(
        command.roomId(),
        "report",
        command.userId().toString(),
        command.hostVersion(),
        command.seq(),
        command.cowatchEpisodeId(),
        command.positionMs(),
        command.status(),
        command.cause(),
        null,
        nextEpisodeJson,
        properties.interval().toArgs(),
        properties.silence().recheck().toMillis(),
        load.loaded(),
        command.provider());
  }

  /** 침묵 인자 — 읽은 점수와 함께. */
  SyncOpArgs silence(DueTimer timer) {
    return new SyncOpArgs(
        timer.roomId(),
        timer.kind().tag(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        timer.score(),
        null,
        properties.interval().toArgs(),
        properties.silence().recheck().toMillis(),
        load.loaded(),
        null);
  }

  /** 방장 교체 인자 — 사건의 방장 버전. */
  SyncOpArgs hostChanged(String roomId, long hostVersion) {
    return new SyncOpArgs(
        roomId,
        "host-changed",
        null,
        hostVersion,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        properties.interval().toArgs(),
        properties.silence().recheck().toMillis(),
        load.loaded(),
        null);
  }

  /**
   * {@code sync-op} 한 번 — 순간 장애면 다시 읽어 들어갔는지 본다.
   *
   * @param applied 다시 읽은 값으로 스크립트가 돌려줬을 코드·사유를 정한다 — 들어가지 않았으면 empty
   * @return 판정이 있으면 다시 읽은 상태·지금으로 만든 그 코드·사유
   */
  SyncScriptResult op(SyncOpArgs args, Function<SyncReadResult, Optional<Verdict>> applied) {
    try {
      return repository.op(args);
    } catch (RuntimeException e) {
      if (!TransientFailures.isTransient(e)) {
        throw e;
      }
      SyncReadResult read;
      try {
        read = repository.read(args.roomId());
      } catch (RuntimeException again) {
        throw e;
      }
      Optional<Verdict> verdict = applied.apply(read);
      if (verdict.isEmpty()) {
        throw e;
      }
      log.atWarn()
          .setMessage("sync.script-timeout-applied")
          .addKeyValue("roomId", args.roomId())
          .addKeyValue("op", args.kind())
          .addKeyValue("error", e.getClass().getName())
          .log();
      return new SyncScriptResult(
          verdict.get().code(), read.nowMs(), verdict.get().detail(), read.state());
    }
  }

  /** 방 상태가 Redis에 없다 — 방 찾기(열린 방이면 그 자리에서 되살림). 끝난 방·없는 방이면 동기화 키를 지운다. */
  Restore restore(String roomId) {
    Optional<RoomSnapshot> room = rooms.find(roomId);
    if (room.isPresent() && SyncRoomScope.from(room.get()).live()) {
      return Restore.RETRY;
    }
    repository.cleanup(roomId);
    return room.isPresent() ? Restore.ENDED : Restore.GONE;
  }

  /** 끝난 방 — 동기화 키를 지운다. */
  void cleanup(String roomId) {
    repository.cleanup(roomId);
  }

  StoredSyncState parse(Map<String, String> state) {
    return StoredSyncState.parse(state, json, properties.interval());
  }

  /**
   * {@code episode} 보고에 넘기는 다음 회차 JSON(SPEC §5.4) — NEXT만 넘긴다. {@code videoId}는 방 OTT 다음 회차 영상, 옛
   * {@code netflixVideoId}는 넷플릭스 방만 같은 값이고 그 밖의 방은 null이다(SPEC-FDH-409-cowatch-api §3.7).
   *
   * @param provider 방 OTT — 읽은 싱크 상태의 값
   */
  String nextJson(Next next, OttProvider provider) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("type", "NEXT");
    body.put("episode", next.episode().ref());
    body.put("videoId", next.episode().videoId());
    body.put("netflixVideoId", provider == OttProvider.NETFLIX ? next.episode().videoId() : null);
    body.put("runtimeMs", next.episode().runtimeMs());
    body.put("final", next.finalEpisode());
    return json.writeValueAsString(body);
  }

  String episodeJson(Object episode) {
    return json.writeValueAsString(episode);
  }
}
