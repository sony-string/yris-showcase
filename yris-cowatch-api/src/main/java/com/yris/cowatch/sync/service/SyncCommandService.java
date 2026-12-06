package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.realtime.TransientFailures;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.sync.dto.interdomain.command.SyncOperationCommand;
import com.yris.cowatch.sync.repository.SyncReadResult;
import com.yris.cowatch.sync.repository.SyncRedisRepository;
import com.yris.cowatch.sync.repository.SyncScriptCode;
import com.yris.cowatch.sync.repository.SyncScriptResult;
import com.yris.cowatch.sync.service.EpisodeSequence.Next;
import com.yris.cowatch.sync.service.EpisodeSequence.Step;
import com.yris.cowatch.sync.service.SyncInitializer.Result;
import com.yris.cowatch.sync.service.SyncScriptRunner.Restore;
import com.yris.cowatch.sync.service.SyncScriptRunner.Verdict;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

/**
 * 방장 보고(SPEC §2 「방장 보고」·§5.3 「보고 흐름」) — STOMP 수신 스레드에서 {@code sync-op} 한 번으로 판정·전이를 끝낸다.
 *
 * <p>먼저 방 도메인 인터페이스로 방장인지 묻는다(SD-20). 방장이 아니면 거기서 끝낸다 — 작품 조회·초기화·동기화 스크립트 없이 버린다. 받아들일지는 여전히
 * {@code sync-op} 안 방장 확인이 정한다(SD-12). {@code episode} 보고는 지금 회차를 읽어 작품 조회로 범위 안 다음 회차를 계산하고, 보고
 * 영상이 그 회차 영상일 때만 스크립트에 넘긴다(SD-30).
 *
 * <p>받아들이면 보고를 받은 이 서버가 바로 새 상태를 한 번 방송하고 보낸 세션에 따로 답하지 않는다. 회차가 바뀌었으면 방송 뒤 회차 사건을, 종료 회차가 끝났으면 작품을
 * 한 번 더 조회해 완료 사건을 낸다(SD-32). 버리는 보고는 어떤 이유든 상태를 바꾸지 않고 오류 큐로도 보내지 않는다(LD-5) — 로그·지표만 남긴다.
 *
 * <p>상태가 없으면 만든 뒤, 방 상태가 Redis에 없으면 방 찾기로 되살린 뒤 한 번 다시 한다. 순간 장애로 끝난 스크립트는 상태를 다시 읽어 그 (방장 버전, 순번)이
 * 들어갔으면 스크립트가 냈을 판정(저장만·방송 원인)대로 처리한다(SPEC §8).
 */
@Slf4j(topic = "com.yris.cowatch.sync")
@Service
public class SyncCommandService {

  static final String TRIGGER = "report";
  static final String EPISODE = "episode";
  static final String TICK = "tick";
  static final String INTERVAL = "interval";

  /** 침묵 마감 배수(SD-24) — 받아들인 보고의 침묵 예약 = 지금 + 3 × max(보고 전 n, 새 n). */
  static final long SILENCE_FACTOR = 3;

  /** 형식 위반 — 원인을 모르므로 지표는 이 태그로 센다. */
  static final String UNKNOWN = "unknown";

  static final String INVALID_REQUEST = "invalid-request";
  static final String NOT_HOST = "not-host";
  static final String EPISODE_MISMATCH = "episode-mismatch";
  static final String NOT_NEXT_EPISODE = "not-next-episode";
  static final String PROVIDER_MISMATCH = "provider-mismatch";
  static final String ROOM_ENDED = "room-ended";
  static final String ROOM_NOT_FOUND = "room-not-found";

  private final RoomAccess rooms;
  private final SyncRedisRepository repository;
  private final SyncScriptRunner scripts;
  private final SyncInitializer initializer;
  private final SyncBroadcaster broadcaster;
  private final CatalogClient catalog;
  private final SyncMetrics metrics;

  SyncCommandService(
      RoomAccess rooms,
      SyncRedisRepository repository,
      SyncScriptRunner scripts,
      SyncInitializer initializer,
      SyncBroadcaster broadcaster,
      CatalogClient catalog,
      SyncMetrics metrics) {
    this.rooms = rooms;
    this.repository = repository;
    this.scripts = scripts;
    this.initializer = initializer;
    this.broadcaster = broadcaster;
    this.catalog = catalog;
    this.metrics = metrics;
  }

  /** 보고 하나 — 어떤 결과도 예외로 올리지 않는다. Redis·DB 실패는 WARN, 예상 못 한 예외는 ERROR로 남기고 버린다. */
  public void report(SyncOperationCommand command) {
    try {
      attempt(command);
    } catch (RuntimeException e) {
      if (TransientFailures.isTransient(e) || e instanceof TransactionException) {
        metrics.op(command.cause(), "unavailable");
        log.atWarn()
            .setMessage("sync.unavailable")
            .addKeyValue("roomId", command.roomId())
            .addKeyValue("op", TRIGGER)
            .addKeyValue("error", e.getClass().getName())
            .log();
      } else {
        metrics.op(command.cause(), "error");
        log.atError()
            .setMessage("sync.error")
            .addKeyValue("roomId", command.roomId())
            .addKeyValue("op", TRIGGER)
            .addKeyValue("error", e.getClass().getName())
            .log();
      }
    }
  }

  /** 형식 위반 보고를 세고 남긴다 — 원인을 모르므로 {@code unknown}으로 센다. */
  public void invalid(String roomId, UUID userId) {
    metrics.op(UNKNOWN, "dropped");
    rejected(roomId, INVALID_REQUEST, null, userId);
  }

  private void dropped(SyncOperationCommand command, String reason) {
    metrics.op(command.cause(), "dropped");
    rejected(command.roomId(), reason, command.cause(), command.userId());
  }

  private void rejected(String roomId, String reason, String cause, UUID userId) {
    metrics.rejected(reason);
    log.atInfo()
        .setMessage("sync.rejected")
        .addKeyValue("roomId", roomId)
        .addKeyValue("reason", reason)
        .addKeyValue("cause", cause)
        .addKeyValue("userId", userId)
        .log();
  }

  private void attempt(SyncOperationCommand command) {
    String roomId = command.roomId();
    if (!rooms.isHost(roomId, command.userId())) {
      dropped(command, NOT_HOST);
      return;
    }
    for (int attempt = 0; attempt < 2; attempt++) {
      StoredSyncState before = null;
      Next next = null;
      if (EPISODE.equals(command.cause())) {
        SyncReadResult read = repository.read(roomId);
        if (read.code() != SyncScriptCode.OK) {
          if (!recover(command, read.code())) {
            return;
          }
          continue;
        }
        before = scripts.parse(read.state());
        // 다른 OTT 보고는 다음 회차 계산 전에 버린다 — 스크립트의 대조와 같은 사유(SPEC-FDH-409-cowatch-api §3.6).
        if (before.provider() != command.provider()) {
          dropped(command, PROVIDER_MISMATCH);
          return;
        }
        if (before.episode().cowatchEpisodeId() != command.cowatchEpisodeId()) {
          dropped(command, EPISODE_MISMATCH);
          return;
        }
        Optional<Step> step = step(before, roomId);
        if (step.isEmpty()) {
          metrics.op(command.cause(), "unavailable");
          return;
        }
        if (!(step.get() instanceof Next found)
            || !command.videoId().equals(found.episode().videoId())) {
          dropped(command, NOT_NEXT_EPISODE);
          return;
        }
        next = found;
      }
      Next expected = next;
      SyncScriptResult result =
          scripts.op(
              scripts.report(
                  command, next == null ? null : scripts.nextJson(next, before.provider())),
              reread -> landed(reread, command, expected));
      switch (result.code()) {
        case OK, EPISODE, COMPLETED -> {
          accepted(command, result, before, next);
          return;
        }
        case STORED -> {
          metrics.op(command.cause(), "stored");
          return;
        }
        case DROPPED -> {
          dropped(command, result.detail());
          return;
        }
        default -> {
          if (!recover(command, result.code())) {
            return;
          }
        }
      }
    }
    metrics.op(command.cause(), "unavailable");
    log.atWarn()
        .setMessage("sync.unavailable")
        .addKeyValue("roomId", roomId)
        .addKeyValue("op", TRIGGER)
        .addKeyValue("error", "retry-exhausted")
        .log();
  }

  /**
   * 상태 없음·방 상태 없음·끝난 방을 처리한다.
   *
   * @return 한 번 다시 해야 하면 true. 끝난 방·없는 방이면 동기화 키를 지우고 버린 뒤 false
   */
  private boolean recover(SyncOperationCommand command, SyncScriptCode code) {
    String roomId = command.roomId();
    switch (code) {
      case NO_STATE -> {
        Result result = initializer.initFound(roomId, TRIGGER);
        if (result == Result.ROOM_ENDED || result == Result.ROOM_NOT_FOUND) {
          scripts.cleanup(roomId);
          dropped(command, result == Result.ROOM_ENDED ? ROOM_ENDED : ROOM_NOT_FOUND);
          return false;
        }
        return true;
      }
      case RESTORE_NEEDED -> {
        Restore restore = scripts.restore(roomId);
        if (restore == Restore.RETRY) {
          return true;
        }
        dropped(command, restore == Restore.ENDED ? ROOM_ENDED : ROOM_NOT_FOUND);
        return false;
      }
      case ROOM_ENDED -> {
        scripts.cleanup(roomId);
        dropped(command, ROOM_ENDED);
        return false;
      }
      default -> throw new IllegalStateException("unexpected sync-op result: " + code);
    }
  }

  private void accepted(
      SyncOperationCommand command, SyncScriptResult result, StoredSyncState before, Next next) {
    StoredSyncState state = scripts.parse(result.state());
    String roomId = command.roomId();
    String cause = result.detail() != null ? result.detail() : command.cause();
    // 건너뛰기는 그 seek 보고가 낳은 방송에만 싣는다 — 스크립트가 원인을 바꿨으면 싣지 않는다.
    String skip = cause.equals(command.cause()) ? command.skip() : null;
    broadcaster.broadcast(roomId, state, result.nowMs(), cause, skip);
    broadcaster.changed(
        roomId, state, cause, command.hostVersion(), command.seq(), command.userId());
    metrics.op(command.cause(), "accepted");
    // 받아들인 지금은 새 상태의 referenceAt이다 — 모호한 결과로 다시 읽은 상태에도 맞다.
    if (result.code() == SyncScriptCode.EPISODE) {
      broadcaster.episodeChanged(
          roomId, before.episode(), next, state.syncVersion(), state.referenceAtMs());
    } else if (result.code() == SyncScriptCode.COMPLETED) {
      List<EpisodeRef> completed =
          EpisodeSequence.completion(
              titleOrEmpty(state, roomId),
              state.provider(),
              state.episode(),
              state.endCowatchEpisodeId());
      broadcaster.episodesCompleted(roomId, completed, state.syncVersion(), state.referenceAtMs());
    }
  }

  /**
   * 모호한 결과의 판정(SPEC §8) — 다시 읽은 ({@code reportHostVersion}, {@code reportSeq})가 보낸 값이면 들어간 것이다.
   * {@code episode}면 회차가 다음 회차로 바뀌었을 때만 들어간 것이고, 종료 회차가 끝났으면 완료다. 들어갔으면 스크립트가 돌려줬을 코드·방송 원인을 그대로
   * 따른다(§5.3) — {@code tick}의 저장만·{@code interval}은 {@link #tickVerdict}.
   *
   * @param next {@code episode} 보고의 다음 회차. 아니면 null
   */
  private Optional<Verdict> landed(SyncReadResult reread, SyncOperationCommand command, Next next) {
    Map<String, String> state = reread.state();
    if (reread.code() != SyncScriptCode.OK
        || !Long.toString(command.hostVersion()).equals(state.get("reportHostVersion"))
        || !Long.toString(command.seq()).equals(state.get("reportSeq"))) {
      return Optional.empty();
    }
    StoredSyncState after = scripts.parse(state);
    if (next != null) {
      return after.episode().cowatchEpisodeId() == next.episode().ref().cowatchEpisodeId()
          ? Optional.of(new Verdict(SyncScriptCode.EPISODE, command.cause()))
          : Optional.empty();
    }
    if (after.completed()) {
      return Optional.of(new Verdict(SyncScriptCode.COMPLETED, command.cause()));
    }
    if (!TICK.equals(command.cause())) {
      return Optional.of(new Verdict(SyncScriptCode.OK, command.cause()));
    }
    return Optional.of(tickVerdict(after, command.roomId()));
  }

  /**
   * 들어간 {@code tick}의 판정 — 스크립트는 방송할 때만 마지막 방송을 위치를 받은 지금과 같은 값으로 쓴다. 다르면 저장만이다. 방송이면 n이 바뀌었을 때
   * {@code interval}이다: 침묵 예약이 지금 + 3 × 새 n보다 뒤면 보고 전 n이 더 컸다. n이 커진 것은 다시 읽은 값으로 가를 수 없어 {@code
   * tick}으로 둔다(보고 전 n이 남지 않는다). 예약을 읽지 못해도 {@code tick}.
   */
  private Verdict tickVerdict(StoredSyncState after, String roomId) {
    Long lastBroadcastAt = after.lastBroadcastAtMs();
    if (lastBroadcastAt == null || lastBroadcastAt != after.referenceAtMs()) {
      return Verdict.of(SyncScriptCode.STORED);
    }
    Optional<Long> silence;
    try {
      silence = repository.silenceScore(roomId);
    } catch (RuntimeException e) {
      silence = Optional.empty();
    }
    boolean shrank =
        silence.isPresent()
            && silence.get() - after.referenceAtMs() > SILENCE_FACTOR * after.reportIntervalMs();
    return new Verdict(SyncScriptCode.OK, shrank ? INTERVAL : TICK);
  }

  /** 다음 회차 계산 — 작품 조회가 실패하면 WARN 뒤 빈 값(그 보고는 버린다). */
  private Optional<Step> step(StoredSyncState current, String roomId) {
    Optional<SupportedTitle> title;
    try {
      title = catalog.findSupportedTitle(current.cowatchTitleId());
    } catch (RuntimeException e) {
      catalogUnavailable(roomId, e);
      return Optional.empty();
    }
    return Optional.of(
        EpisodeSequence.after(
            title, current.provider(), current.episode(), current.endCowatchEpisodeId()));
  }

  /** 완료 사건의 작품 — 조회가 실패하면 WARN 뒤 빈 값으로 계산한다(범위 끝 회차 완료는 그래도 낸다). */
  private Optional<SupportedTitle> titleOrEmpty(StoredSyncState state, String roomId) {
    try {
      return catalog.findSupportedTitle(state.cowatchTitleId());
    } catch (RuntimeException e) {
      catalogUnavailable(roomId, e);
      return Optional.empty();
    }
  }

  private static void catalogUnavailable(String roomId, RuntimeException e) {
    log.atWarn()
        .setMessage("sync.unavailable")
        .addKeyValue("roomId", roomId)
        .addKeyValue("op", "catalog")
        .addKeyValue("error", e.getClass().getName())
        .log();
  }
}
