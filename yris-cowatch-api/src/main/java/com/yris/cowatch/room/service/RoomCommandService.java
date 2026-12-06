package com.yris.cowatch.room.service;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.common.exception.YrisException;
import com.yris.cowatch.common.id.UuidV7;
import com.yris.cowatch.common.profile.GuestRoomNaming;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.security.JoinCodeHasher;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.room.dto.interdomain.command.CreateRoomCommand;
import com.yris.cowatch.room.entity.Room;
import com.yris.cowatch.room.moderation.RoomTitleModerator;
import com.yris.cowatch.room.moderation.Verdict;
import com.yris.cowatch.room.repository.JoinGate;
import com.yris.cowatch.room.repository.JoinOutcome;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.repository.RoomState;
import com.yris.cowatch.room.repository.RoomSummary;
import com.yris.cowatch.schedule.service.ScheduleException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 공개방 생성과 입장.
 *
 * <p>생성 검사 순서: 편성 ID(시스템 계정만) → 형식(입장 코드 포함) → 금칙어 → 작품 지원 → 회차 범위 → 생성 잠금 → 방장 방 수 → 입장 코드 해시 →
 * RDS(편성 잇기 포함) → Redis. 외부 호출(작품 조회)은 잠금 전에 끝낸다 — 잠금을 잡은 채 느린 호출을 기다리지 않게. 비번방 코드 해시는 잠금 안, 방장 방 수
 * 검사 뒤에 계산한다 — 잠금·상한으로 끝나는 요청이 BCrypt 비용을 치르지 않게. 방 행과 생성자 참여 행은 한 트랜잭션이고, Redis 쓰기·사건 발행·잠금 해제는 그
 * 커밋 뒤다. Redis 쓰기가 실패하면 방 행은 남기고 5xx로 답한다 — 복구가 되살리고, 아무도 오지 않으면 빈 방 규칙으로 끝난다.
 *
 * <p>입장은 입장 스크립트 한 번으로 판정한다. 강퇴·종료와 어떤 순서로 겹쳐도 판정이 하나로 수렴하고, 동시 입장은 "새 참여"를 한 번만 돌려준다. 비번방은 스크립트 앞에
 * 강퇴 선판정·입장 코드 대조·사용자별 시도 횟수 제한(비회원은 접속 IP별 제한도)을 둔다.
 *
 * <p>생성·입장 판정마다 INFO 한 줄({@code room.create}·{@code room.join})을 남긴다. 방제·코드·토큰 값은 싣지 않는다. 이와 따로 이용
 * 사건({@code room_create}는 생성 성공만, {@code room_join}은 서비스에 닿은 모든 입장 판정)을 기록기로 남긴다.
 */
@Slf4j
@Service
public class RoomCommandService {

  /** 방 지표의 봇이 연 방 태그 — 값은 {@code true}·{@code false}. */
  private static final String BOT_ROOM_TAG = "bot_room";

  private static final String ROOM_NOT_FOUND = RoomErrorCode.ROOM_NOT_FOUND.slug();
  private static final String ROOM_ENDED = RoomErrorCode.ROOM_ENDED.slug();

  private static final String WRONG_CODE = "WRONG_CODE";
  private static final String ATTEMPTS_EXCEEDED = "ATTEMPTS_EXCEEDED";

  private final RoomTitleModerator moderator;
  private final CatalogClient catalog;
  private final RoomRedisRepository redis;
  private final RoomRowRepository rows;
  private final RoomWriter writer;
  private final RoomLookup lookup;
  private final SnapshotAssembler snapshots;
  private final ApplicationEventPublisher events;
  private final RoomProperties properties;
  private final MeterRegistry meters;
  private final Clock clock;
  private final JoinCodeHasher hasher;
  private final UsageEventRecorder usageEvents;
  private final GuestRoomNaming guestRoomNaming;

  public RoomCommandService(
      RoomTitleModerator moderator,
      CatalogClient catalog,
      RoomRedisRepository redis,
      RoomRowRepository rows,
      RoomWriter writer,
      RoomLookup lookup,
      SnapshotAssembler snapshots,
      ApplicationEventPublisher events,
      RoomProperties properties,
      MeterRegistry meters,
      Clock clock,
      JoinCodeHasher hasher,
      UsageEventRecorder usageEvents,
      GuestRoomNaming guestRoomNaming) {
    this.moderator = moderator;
    this.catalog = catalog;
    this.redis = redis;
    this.rows = rows;
    this.writer = writer;
    this.lookup = lookup;
    this.snapshots = snapshots;
    this.events = events;
    this.properties = properties;
    this.meters = meters;
    this.clock = clock;
    this.hasher = hasher;
    this.usageEvents = usageEvents;
    this.guestRoomNaming = guestRoomNaming;
  }

  /**
   * 방을 만든다 — 생성자가 방장이자 참여자다. 비번방이면 입장 코드의 해시를 RDS·Redis에 쓴다.
   *
   * @return 방장이 받는 모양의 스냅샷
   * @throws InvalidRequestException 형식 위반·비번방 입장 코드 누락·형식 위반·공개방에 입장 코드
   * @throws RoomAccessException {@code room-title-rejected} · {@code anime-not-supported} · {@code
   *     episode-range-invalid} · {@code room-creation-in-progress} · {@code
   *     host-room-limit-reached}
   * @throws ScheduleException 회원 토큰이 편성 ID를 실으면 {@code schedule-slot-forbidden}(다른 검사보다 먼저), 편성 잇기가
   *     실패하면 {@code schedule-slot-not-found} · {@code schedule-slot-mismatch} · {@code
   *     schedule-slot-not-open}(방 행도 남지 않는다)
   */
  public RoomSnapshot create(CreateRoomCommand command) {
    String roomId = null;
    String result = null;
    try {
      if (command.scheduleSlotId() != null && !command.usage().systemAccount()) {
        throw ScheduleException.slotForbidden();
      }
      String title = RoomTitles.normalize(command.title(), properties.titleMaxLength());
      boolean privateRoom = command.visibility() == RoomVisibility.PRIVATE;
      if (!privateRoom && command.joinCode() != null) {
        throw new InvalidRequestException();
      }
      if (privateRoom && !JoinCodes.valid(command.joinCode())) {
        result = JoinCodes.FORMAT_INVALID;
        throw new InvalidRequestException(JoinCodes.INVALID_DETAIL);
      }
      rejectForbiddenWords(command.userId(), title);
      SupportedTitle supported =
          catalog
              .findSupportedTitle(command.cowatchTitleId())
              .orElseThrow(() -> new RoomAccessException(RoomErrorCode.ANIME_NOT_SUPPORTED));
      requireRange(supported, command.startCowatchEpisodeId(), command.endCowatchEpisodeId());
      requireStartLink(supported, command.startCowatchEpisodeId(), command.provider());

      boolean bySystem = command.usage().systemAccount();
      Room.RoomSpec spec =
          new Room.RoomSpec(
              title,
              command.cowatchTitleId(),
              command.startCowatchEpisodeId(),
              command.endCowatchEpisodeId(),
              bySystem,
              command.provider());
      String token = UUID.randomUUID().toString();
      if (!redis.tryCreateLock(command.userId(), token, properties.createLockTtl())) {
        throw new RoomAccessException(RoomErrorCode.ROOM_CREATION_IN_PROGRESS);
      }
      try {
        // 편성 방은 봇이 일반 방과 따로 연다 — 방장 방 수 상한을 세지 않는다(cowatch-api#47).
        if (!bySystem || command.scheduleSlotId() == null) {
          requireBelowHostLimit(command.userId());
        }
        String joinCodeHash = privateRoom ? hasher.hash(command.joinCode()) : null;
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        RoomWriter.Inserted inserted =
            privateRoom
                ? writer.insertPrivateRoom(
                    UuidV7.next(now),
                    spec,
                    command.userId(),
                    now,
                    joinCodeHash,
                    command.scheduleSlotId())
                : writer.insertPublicRoom(
                    UuidV7.next(now), spec, command.userId(), now, command.scheduleSlotId());
        Room room = inserted.room();
        roomId = RoomIds.of(room.getRoomUid());
        RoomState written = stateOf(roomId, room);
        redis.create(
            written,
            summaryOf(roomId, room, Optional.of(supported), inserted.scheduledStartsAt()),
            joinCodeHash);
        clearReplacedSchedule(roomId, inserted.replacedRoomUid());
        RoomSnapshot snapshot =
            snapshots.open(
                redis.findState(roomId).orElse(written), command.userId(), Optional.of(supported));
        events.publishEvent(new RoomCreated(snapshot, now, room.isCreatedBySystem()));
        meters.counter("yris.room.created", BOT_ROOM_TAG, String.valueOf(bySystem)).increment();
        result = "CREATED";
        usageEvents.roomCreated(
            command.usage(), command.cowatchTitleId(), supported.animeId(), command.visibility());
        return snapshot;
      } finally {
        redis.releaseCreateLock(command.userId(), token);
      }
    } catch (YrisException e) {
      result = result == null ? e.errorCode().slug() : result;
      throw e;
    } catch (RuntimeException e) {
      result = result == null ? "error" : result;
      throw e;
    } finally {
      log.atInfo()
          .setMessage("room.create")
          .addKeyValue("roomId", roomId)
          .addKeyValue("userId", command.userId())
          .addKeyValue("result", result)
          .log();
    }
  }

  /**
   * 편성이 새 방으로 옮겨 갔으면 옛 방 로비 요약의 편성 시작 시각을 지운다 — 빈 방 규칙으로 끝날 때까지 살아 있는 옛 방이 같은 편성의 로비 카드·방 응답으로 남지
   * 않게(편성표 계약 「봇 방과 잇기」). 새 방은 이미 커밋·Redis에 들어갔으니 실패해도 생성은 성공으로 두고 WARN만 남긴다 — 요약 복구는 편성 표에서 옛 방을
   * null로 다시 읽는다.
   *
   * @param roomId 새 방
   * @param replacedRoomUid 이 생성 전에 편성에 이어져 있던 방. 없으면 null
   */
  private void clearReplacedSchedule(String roomId, UUID replacedRoomUid) {
    if (replacedRoomUid == null) {
      return;
    }
    String replacedRoomId = RoomIds.of(replacedRoomUid);
    if (replacedRoomId.equals(roomId)) {
      return;
    }
    try {
      redis.clearSummarySchedule(replacedRoomId);
    } catch (RuntimeException e) {
      log.atWarn()
          .setMessage("room.create.schedule-clear-failed")
          .addKeyValue("roomId", roomId)
          .addKeyValue("replacedRoomId", replacedRoomId)
          .addKeyValue("cause", e.toString())
          .log();
    }
  }

  /**
   * 열린 방에 입장한다. 이미 참여자면 그대로 통과한다(멱등) — 첫 입장 시각은 덮지 않는다.
   *
   * <p>공개방은 입장 코드를 보지 않는다(형식이 틀려도 무시). 비번방 판정 순서: 강퇴 선판정 → 코드 없음이면 참여자만 통과 → 형식 → 시도 예약 → 대조 →
   * (맞으면) 예약 되돌림 → 입장. 강퇴자에게는 대조 비용을 쓰지 않고 코드 정답 여부도 알려 주지 않는다. 되돌림은 대조가 참일 때만 한다 — 대조 중 예외나 되돌림
   * 실패는 올린 횟수를 남긴 채 5xx다. 시도 횟수는 접근 통제라 Redis 장애 때 통과시키지 않는다.
   *
   * @param joinCode 입장 코드 — 없음(null)과 빈 문자열(형식 위반)을 가른다
   * @param usage 요청의 이용 사건 기록 문맥
   * @param guest 비회원 입장이면 요청 정보 — 입장 코드 시도를 사용자 키에 더해 접속 IP 키로도 세고(같은 한도), 들어오면 그 방 이름을 정한다. 회원이면
   *     null
   * @return 참여자가 받는 모양의 스냅샷
   * @throws RoomAccessException {@code room-not-found} · {@code room-ended} · {@code kicked} ·
   *     {@code join-condition-failed} · {@code join-attempts-exceeded}
   * @throws InvalidRequestException 비번방 입장 코드 형식 위반
   */
  public RoomSnapshot join(
      String roomId, UUID userId, String joinCode, UsageContext usage, GuestJoin guest) {
    String guestIp = guest == null ? null : guest.clientIp();
    String result = null;
    RuntimeException failure = null;
    try {
      if (RoomIds.parse(roomId).isEmpty()) {
        throw new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND);
      }
      JoinGate gate = gate(roomId, userId);
      Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
      JoinOutcome outcome;
      if (gate.visibility() == RoomVisibility.PUBLIC) {
        outcome = joinScript(roomId, userId, now, true);
      } else if (gate.kicked()) {
        throw new RoomAccessException(RoomErrorCode.KICKED);
      } else if (joinCode == null) {
        outcome = joinScript(roomId, userId, now, false);
        if (outcome == JoinOutcome.CODE_REQUIRED) {
          result = JoinOutcome.CODE_REQUIRED.name();
          throw new RoomAccessException(RoomErrorCode.JOIN_CONDITION_FAILED);
        }
      } else {
        if (!JoinCodes.valid(joinCode)) {
          result = JoinCodes.FORMAT_INVALID;
          throw new InvalidRequestException(JoinCodes.INVALID_DETAIL);
        }
        RoomProperties.JoinAttempts attempts = properties.joinAttempts();
        long retryAfterMs =
            redis.reserveJoinAttempt(userId, guestIp, attempts.limit(), attempts.window());
        if (retryAfterMs > 0) {
          result = ATTEMPTS_EXCEEDED;
          throw RoomAccessException.joinAttemptsExceeded(retryAfterMs);
        }
        if (!hasher.matches(joinCode, gate.joinCodeHash())) {
          result = WRONG_CODE;
          throw new RoomAccessException(RoomErrorCode.JOIN_CONDITION_FAILED);
        }
        redis.releaseJoinAttempt(userId, guestIp);
        outcome = joinScript(roomId, userId, now, true);
      }
      if (outcome == JoinOutcome.KICKED) {
        throw new RoomAccessException(RoomErrorCode.KICKED);
      }
      result = outcome.name();
      if (guest != null) {
        // 입장 알림·스냅샷이 그 방 이름을 읽으므로 둘보다 먼저 정한다. 새 이름은 새 참여일 때만 받는다 — 다시 들어온 방이면
        // 있던 이름, 이름이 없으면 그동안 보이던 이름(토큰의 이름)을 그 방 이름으로 남긴다.
        guestRoomNaming.assign(
            roomId, guest.name(), guest.acceptLanguage(), outcome == JoinOutcome.NEW);
      }
      if (outcome == JoinOutcome.NEW) {
        events.publishEvent(new RoomJoined(roomId, userId, now, usage.systemAccount()));
      }
      RoomState state =
          redis
              .findState(roomId)
              .orElseThrow(() -> new RoomAccessException(RoomErrorCode.ROOM_ENDED));
      return snapshots.open(state, userId);
    } catch (YrisException e) {
      failure = e;
      result = result == null ? e.errorCode().slug() : result;
      throw e;
    } catch (RuntimeException e) {
      failure = e;
      result = result == null ? "error" : result;
      throw e;
    } finally {
      meters
          .counter(
              "yris.room.join",
              "result",
              String.valueOf(result),
              BOT_ROOM_TAG,
              botRoom(roomId, result))
          .increment();
      log.atInfo()
          .setMessage("room.join")
          .addKeyValue("roomId", roomId)
          .addKeyValue("userId", userId)
          .addKeyValue("result", result)
          .log();
      usageEvents.roomJoined(usage, RoomJoinEvents.outcome(result, failure));
    }
  }

  /**
   * 입장 지표의 봇이 연 방 태그 — 로비 요약을 한 번 읽는다. 방이 없거나 끝난 결과는 읽지 않고, 요약이 없거나 읽지 못해도 거짓이다(입장 응답은 바뀌지 않는다).
   */
  private String botRoom(String roomId, String result) {
    if (ROOM_NOT_FOUND.equals(result) || ROOM_ENDED.equals(result)) {
      return "false";
    }
    try {
      return String.valueOf(
          redis.findSummary(roomId).map(RoomSummary::createdBySystem).orElse(false));
    } catch (RuntimeException e) {
      log.atDebug()
          .setMessage("room.join.bot-room-unread")
          .addKeyValue("roomId", roomId)
          .addKeyValue("cause", e.toString())
          .log();
      return "false";
    }
  }

  /** 입장 판정 읽기 — Redis에 없으면 방 찾기 규칙(열린 방은 되살림)을 탄 뒤 다시 읽는다. */
  private JoinGate gate(String roomId, UUID userId) {
    Optional<JoinGate> gate = redis.joinGate(roomId, userId);
    if (gate.isPresent()) {
      return gate.get();
    }
    requireOpen(lookup.find(roomId, "join"));
    Optional<JoinGate> restored = redis.joinGate(roomId, userId);
    if (restored.isPresent()) {
      return restored.get();
    }
    // 되살린 뒤 곧바로 끝났다 — 끝난 방 규칙을 따른다.
    requireOpen(lookup.find(roomId, "join"));
    throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
  }

  /** 입장 스크립트 — 방 상태가 없으면 되살린 뒤 한 번 더 돌린다. */
  private JoinOutcome joinScript(String roomId, UUID userId, Instant now, boolean allowNew) {
    JoinOutcome outcome = redis.join(roomId, userId, now.toEpochMilli(), allowNew);
    if (outcome == JoinOutcome.MISSING) {
      requireOpen(lookup.find(roomId, "join"));
      outcome = redis.join(roomId, userId, now.toEpochMilli(), allowNew);
      if (outcome == JoinOutcome.MISSING) {
        // 되살린 뒤 곧바로 끝났다 — 끝난 방 규칙을 따른다.
        requireOpen(lookup.find(roomId, "join"));
        throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
      }
    }
    return outcome;
  }

  /** 걸린 낱말은 WARN 로그에만 남긴다 — 응답에 알려 주면 우회 표기를 찾는 탐침이 된다. */
  private void rejectForbiddenWords(UUID userId, String title) {
    Verdict verdict = moderator.check(title);
    if (verdict.rejected()) {
      log.warn(
          "room title rejected userId={} matchedWord={} matchedCandidate={}",
          userId,
          verdict.matchedWord(),
          verdict.matchedCandidate());
      throw new RoomAccessException(RoomErrorCode.ROOM_TITLE_REJECTED);
    }
  }

  /** 두 회차가 그 작품의 회차이고 (시즌, 화) 순서로 시작 ≤ 끝이어야 한다. 시즌을 걸쳐도 되고 링크 상태는 보지 않는다. */
  private static void requireRange(SupportedTitle title, long start, long end) {
    Optional<TitleEpisodes.Position> from = TitleEpisodes.locate(title, start);
    Optional<TitleEpisodes.Position> to = TitleEpisodes.locate(title, end);
    if (from.isEmpty() || to.isEmpty() || from.get().compareTo(to.get()) > 0) {
      throw new RoomAccessException(RoomErrorCode.EPISODE_RANGE_INVALID);
    }
  }

  /**
   * 시작 회차에 방 OTT 링크가 있어야 한다 — 두 OTT 모두(SD-24). 범위 중간·끝 회차는 보지 않는다(싱크가 링크 없는 회차를 건너뛴다). 거절 본문은 범위
   * 위반과 같다(OTT·회차를 따로 싣지 않는다).
   */
  private static void requireStartLink(SupportedTitle title, long start, OttProvider provider) {
    boolean linked =
        title.seasons().stream()
            .flatMap(season -> season.episodes().stream())
            .filter(episode -> episode.cowatchEpisodeId() == start)
            .anyMatch(episode -> episode.link(provider).isPresent());
    if (!linked) {
      throw new RoomAccessException(RoomErrorCode.EPISODE_RANGE_INVALID);
    }
  }

  /**
   * 생성 잠금 안에서 RDS의 내가 방장인 열린 방을 센다 — 위임받은 방도 센다. 입장 코드 해시 전에 거절하려는 미리 확인이고, 저장 트랜잭션이 사람 잠금 아래에서 한 번
   * 더 센다(그 사이 위임으로 방장이 된 경우).
   */
  private void requireBelowHostLimit(UUID userId) {
    if (rows.countLiveHosted(userId) >= properties.hostRoomLimit()) {
      throw new RoomAccessException(RoomErrorCode.HOST_ROOM_LIMIT_REACHED);
    }
  }

  /** 열린 방이 아니면 거절한다 — 없는 방 {@code room-not-found}, 끝난 방 {@code room-ended}. */
  private static void requireOpen(Optional<RoomView> view) {
    if (view.isEmpty()) {
      throw new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND);
    }
    switch (view.get()) {
      case RoomView.Open open -> {
        // 열린 방 — 통과
      }
      case RoomView.Ended ended -> throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
    }
  }

  private static RoomState stateOf(String roomId, Room room) {
    return new RoomState(
        roomId,
        RoomStatus.LIVE,
        room.getVisibility(),
        room.getTitle(),
        room.getCowatchTitleId(),
        room.getStartCowatchEpisodeId(),
        room.getEndCowatchEpisodeId(),
        room.getHostUid(),
        room.getHostVersion(),
        room.getCreatedAt().toEpochMilli(),
        0,
        room.getProvider());
  }

  /**
   * 생성 때 요약의 지금 회차는 시작 회차다.
   *
   * @param scheduledStartsAt 이은 편성의 시작 시각. 편성 방이 아니면 null
   */
  private static RoomSummary summaryOf(
      String roomId, Room room, Optional<SupportedTitle> title, Instant scheduledStartsAt) {
    EpisodeRange range =
        TitleEpisodes.range(title, room.getStartCowatchEpisodeId(), room.getEndCowatchEpisodeId());
    return new RoomSummary(
        roomId,
        room.getTitle(),
        room.getVisibility(),
        TitleEpisodes.summaryAnime(room.getCowatchTitleId(), title),
        range,
        range.start(),
        room.getHostUid(),
        room.getCreatedAt(),
        room.isCreatedBySystem(),
        scheduledStartsAt,
        room.getProvider());
  }
}
