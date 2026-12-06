package com.yris.cowatch.room.service;

import com.yris.cowatch.common.event.MemberKicked;
import com.yris.cowatch.common.event.SessionControl;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.room.repository.KickOutcome;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.event.Level;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 방장의 참여자 강퇴.
 *
 * <p>검사 순서: 방 ID 형식 → 자기 자신 → 강퇴 스크립트. 자기 지정은 Redis를 읽지 않고 거부한다. 스크립트는 권한을 대상 상태보다 먼저 보므로 비방장은 누가
 * 강퇴됐는지 떠볼 수 없다. 강퇴 API는 RDS를 쓰지 않는다 — 스크립트 한 번과 사건이 전부이고, 기록은 사건을 받은 기록 경로가 비동기로 남긴다.
 *
 * <p>강퇴에 성공하면 {@link MemberKicked}를 먼저 내고 세션 회수를 부른다. 사건을 먼저 내야 기록·방송이 회수(브로커) 상태와 무관하게 남는다. 이미 강퇴된
 * 대상은 사건 없이 회수만 다시 부른다 — 회수가 실패한 강퇴를 같은 요청으로 다시 보내면 회수만 다시 한다. 회수 실패는 강퇴 표시를 두고 5xx로 올린다.
 *
 * <p>요청마다 최종 판정 때 한 줄 {@code room.kick}(roomId·요청자·대상·결과)과 지표 {@code yris.room.kick{result}}를 남긴다.
 * 성공과 이미 강퇴됨은 사건·회수 전에 남긴다. 스크립트가 예외로 끝나 결과를 모르면 WARN으로 {@code unknown}을 남긴다 — 실제로는 반영됐을 수 있고, 다시
 * 보내면 회수만 한다.
 */
@Slf4j
@Service
public class KickService {

  private final RoomRedisRepository redis;
  private final RoomLookup lookup;
  private final SessionControl sessions;
  private final ApplicationEventPublisher events;
  private final MeterRegistry meters;
  private final Clock clock;

  public KickService(
      RoomRedisRepository redis,
      RoomLookup lookup,
      SessionControl sessions,
      ApplicationEventPublisher events,
      MeterRegistry meters,
      Clock clock) {
    this.redis = redis;
    this.lookup = lookup;
    this.sessions = sessions;
    this.events = events;
    this.meters = meters;
    this.clock = clock;
  }

  /**
   * 참여자를 강퇴한다.
   *
   * @param roomId 방
   * @param requesterId 요청자 — 지금 방장이어야 한다
   * @param targetId 강퇴할 참여자
   * @throws RoomAccessException {@code room-not-found} · {@code room-ended} · {@code not-host} ·
   *     {@code not-a-member} · {@code cannot-kick-self}
   */
  public void kick(String roomId, UUID requesterId, UUID targetId) {
    if (RoomIds.parse(roomId).isEmpty()) {
      throw reject(roomId, requesterId, targetId, "not_found", RoomErrorCode.ROOM_NOT_FOUND);
    }
    if (requesterId.equals(targetId)) {
      throw reject(roomId, requesterId, targetId, "self", RoomErrorCode.CANNOT_KICK_SELF);
    }
    KickOutcome outcome = runScript(roomId, requesterId, targetId);
    if (outcome == KickOutcome.MISSING) {
      requireOpen(roomId, requesterId, targetId, lookup.find(roomId, "kick"));
      outcome = runScript(roomId, requesterId, targetId);
      if (outcome == KickOutcome.MISSING) {
        // 되살린 뒤 곧바로 끝났다 — 끝난 방 규칙을 따른다.
        requireOpen(roomId, requesterId, targetId, lookup.find(roomId, "kick"));
        throw reject(roomId, requesterId, targetId, "ended", RoomErrorCode.ROOM_ENDED);
      }
    }
    switch (outcome) {
      case NOT_HOST ->
          throw reject(roomId, requesterId, targetId, "not_host", RoomErrorCode.NOT_HOST);
      case SELF ->
          throw reject(roomId, requesterId, targetId, "self", RoomErrorCode.CANNOT_KICK_SELF);
      case NOT_MEMBER ->
          throw reject(roomId, requesterId, targetId, "not_member", RoomErrorCode.NOT_A_MEMBER);
      case ALREADY_KICKED -> {
        record(roomId, requesterId, targetId, "already_kicked", Level.INFO);
        revoke(roomId, requesterId, targetId);
      }
      case KICKED -> {
        Instant at = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        record(roomId, requesterId, targetId, "kicked", Level.INFO);
        events.publishEvent(new MemberKicked(roomId, targetId, requesterId, at));
        revoke(roomId, requesterId, targetId);
      }
      case MISSING -> throw new IllegalStateException("MISSING은 앞에서 처리한다");
    }
  }

  private KickOutcome runScript(String roomId, UUID requesterId, UUID targetId) {
    try {
      return redis.kick(roomId, requesterId, targetId);
    } catch (RuntimeException e) {
      record(roomId, requesterId, targetId, "unknown", Level.WARN);
      throw e;
    }
  }

  private void requireOpen(
      String roomId, UUID requesterId, UUID targetId, Optional<RoomView> view) {
    if (view.isEmpty()) {
      throw reject(roomId, requesterId, targetId, "not_found", RoomErrorCode.ROOM_NOT_FOUND);
    }
    switch (view.get()) {
      case RoomView.Open open -> {
        // 열린 방 — 스크립트를 다시 돌린다.
      }
      case RoomView.Ended ended ->
          throw reject(roomId, requesterId, targetId, "ended", RoomErrorCode.ROOM_ENDED);
    }
  }

  /** 회수 — 실패하면 강퇴 표시는 두고 ERROR·지표를 남긴 뒤 다시 던진다(공통 처리기가 500으로 낸다). */
  private void revoke(String roomId, UUID requesterId, UUID targetId) {
    try {
      sessions.revoke(roomId, targetId);
    } catch (RuntimeException e) {
      meters.counter("yris.room.kick.revoke.failed").increment();
      log.atError()
          .setMessage("room.kick.revoke-failed")
          .addKeyValue("roomId", roomId)
          .addKeyValue("userId", requesterId)
          .addKeyValue("targetId", targetId)
          .addKeyValue("exception", e.getClass().getName())
          .log();
      throw e;
    }
  }

  private RoomAccessException reject(
      String roomId, UUID requesterId, UUID targetId, String result, RoomErrorCode code) {
    record(roomId, requesterId, targetId, result, Level.INFO);
    return new RoomAccessException(code);
  }

  private void record(String roomId, UUID requesterId, UUID targetId, String result, Level level) {
    meters.counter("yris.room.kick", "result", result).increment();
    log.atLevel(level)
        .setMessage("room.kick")
        .addKeyValue("roomId", roomId)
        .addKeyValue("userId", requesterId)
        .addKeyValue("targetId", targetId)
        .addKeyValue("result", result)
        .log();
  }
}
