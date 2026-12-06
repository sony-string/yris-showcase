package com.yris.cowatch.room.service;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.realtime.TransientFailures;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.room.dto.interdomain.result.HostChangeResult;
import com.yris.cowatch.room.repository.HostScriptResult;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRow;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.repository.RoomState;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 방 쓰기 포트 — 방 종료와 방장 교체. 실시간 접속 기능(빈 방 타이머·회차 완료·방장 유예)과 대체 구현의 조작 API가 부른다.
 *
 * <p>순서는 늘 RDS 먼저다: RDS 방 행을 조건부 UPDATE 한 문장으로 커밋한 뒤 Redis 스크립트를 돌리고 사건을 낸다. 그래서 복구 원천(RDS)이
 * Redis보다 뒤처지지 않고, 끝난 방이 되살아나지 않는다. 멱등이다 — 실패는 호출자에게 예외로 돌려 같은 요청을 다시 부르게 한다.
 */
@Slf4j
@Service
public class RoomLifecycle {

  /** 종료 사유. {@code RESET}은 대체 구현의 초기화 전용이다. */
  static final Set<String> END_REASONS = Set.of("EPISODE_COMPLETED", "EMPTY_TIMEOUT", "RESET");

  /** 방장 교체 사유 — 유예 만료 위임 하나다. 수동 위임은 없다. */
  static final Set<String> HOST_CHANGE_REASONS = Set.of("GRACE_EXPIRED");

  private final RoomRowRepository rows;
  private final RoomWriter writer;
  private final RoomRedisRepository redis;
  private final RoomLookup lookup;
  private final RoomRestorer restorer;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public RoomLifecycle(
      RoomRowRepository rows,
      RoomWriter writer,
      RoomRedisRepository redis,
      RoomLookup lookup,
      RoomRestorer restorer,
      ApplicationEventPublisher events,
      Clock clock) {
    this.rows = rows;
    this.writer = writer;
    this.redis = redis;
    this.lookup = lookup;
    this.restorer = restorer;
    this.events = events;
    this.clock = clock;
  }

  /**
   * 방을 끝낸다 — RDS 방 행을 끝내고, 방 키·로비 요약·필터 집합·작품 집계를 지운 뒤 {@link RoomEnded}를 낸다.
   *
   * <p>이미 끝난 방이면 RDS를 바꾸지 않고 종료 스크립트와 사건을 다시 실행해 성공으로 끝낸다. 사건의 사유는 RDS에 남은 첫 종료 사유다.
   *
   * <p>이번 호출의 종료 스크립트가 Redis 방 상태를 지웠는지를 돌려주고 사건에도 싣는다. 방 상태는 한 번만 지워지므로, 두 종료 경로가 겹치거나 한 경로가 RDS를
   * 끝낸 뒤 실패해 다시 불러도(로비 대조의 끝난 방 청소 포함) 방 하나에 참은 한 번이다. RDS를 이번에 끝냈는지로 가르지 않는다 — RDS를 끝낸 뒤 Redis에서
   * 실패해 다시 부르면 그 호출은 RDS를 바꾸지 않지만 실제로 방을 끝낸 쪽이다. 스크립트는 돌았는데 응답만 잃었거나 끝낼 때 방 상태가 이미 없던 방은 어느 호출도 참이
   * 아니다(두 번 세는 것보다 안 세는 쪽을 고른다).
   *
   * @param reason {@code EPISODE_COMPLETED}·{@code EMPTY_TIMEOUT}·{@code RESET} — 방장 후보가 없으면 호출자가
   *     위임을 보류하고 빈 방으로 끝낸다
   * @return 이번 호출이 방 상태를 지웠는지
   * @throws IllegalArgumentException 모르는 사유
   * @throws RoomAccessException {@code room-not-found}
   */
  public boolean end(String roomId, String reason) {
    if (!END_REASONS.contains(reason)) {
      throw new IllegalArgumentException("unknown end reason: " + reason);
    }
    UUID roomUid = requireRoomUid(roomId);
    Instant now = clock.instant();
    rows.endIfLive(roomUid, reason, now);
    RoomRow row =
        rows.find(roomUid).orElseThrow(() -> new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND));
    boolean endedNow = redis.end(roomId, row.cowatchTitleId(), row.visibility());
    events.publishEvent(
        new RoomEnded(roomId, row.endReason(), now, endedNow, row.createdBySystem()));
    return endedNow;
  }

  /**
   * 방장을 바꾼다 — 지금 방장 버전이 기대값과 같을 때만 RDS 방장·버전을 커밋하고, Redis는 늘 RDS 방장에 맞춘다.
   *
   * <p>조건부 UPDATE가 0행이면(대상이 이미 방장이거나 다른 교체가 먼저 반영됐으면) 버전을 올리지 않고 RDS의 지금 (방장, 버전)으로 스크립트를 돌린다. 그
   * RDS 방장이 교체 커밋 뒤 강퇴돼 참여자가 아니면, RDS의 지금 버전을 기대값으로 한 번 더 교체해 이번 대상으로 덮는다 — 두 번째도 0행이면 RDS 값으로
   * 스크립트만 돌리고 보정은 더 하지 않는다(보정이 보정을 부르지 않게).
   *
   * <p>새 방장이 이 방이 아닌 열린 방의 방장이어도 바꾼다 — 위임에서 다른 후보가 없을 때와 stub 조작이 쓴다. 교체는 새 방장의 사람 잠금 아래 한 트랜잭션이라
   * 같은 사람을 두고 방 생성과 겹치면 뒤쪽이 앞쪽 커밋을 본다. 그런 사람을 피해야 하면 {@link #changeHostUnlessHostingElsewhere}.
   *
   * <p>결과는 이번 호출의 조건부 UPDATE가 행을 바꿨거나 스크립트가 Redis를 옮겼으면 {@code CHANGED}, 둘 다 아니면 {@code SAME}이다.
   * 돌려주는 (방장, 버전)은 스크립트가 돌려준 Redis의 지금 값이고, 그 값으로 {@link HostChanged}를 낸다. 돌려받은 버전이 기대값보다 크고 방장이
   * 유예를 건 이전 방장이 아닌지는 호출자가 본다 — 강퇴 보정은 버전을 둘 올릴 수 있어 「기대값 + 1」로 보면 안 된다.
   *
   * @param reason {@code GRACE_EXPIRED} — 사건과 {@code room.host-changed} 본문에 그대로 실린다
   * @param expectedHostVersion 유예를 시작할 때의 방장 버전
   * @throws RoomAccessException {@code room-not-found} · {@code room-ended} · {@code not-a-member}
   * @throws IllegalArgumentException 모르는 사유
   */
  public HostChangeResult changeHost(
      String roomId, UUID newHostId, String reason, long expectedHostVersion) {
    return change(roomId, newHostId, reason, expectedHostVersion, true);
  }

  /**
   * {@link #changeHost}와 같되, 새 방장이 이 방이 아닌 열린 방의 방장이면 RDS·Redis를 바꾸지 않고 사건도 내지 않은 채 {@code
   * HOST_ELSEWHERE}를 돌려준다 — 위임이 다른 방의 방장이 아닌 후보에게 먼저 넘길 때 쓴다. 확인과 교체는 새 방장의 사람 잠금 아래 한 트랜잭션이라, 후보를
   * 가린 뒤 그 사이 다른 방의 방장이 된 사람(두 방의 위임이 같은 사람을 고른 경우 포함)을 여기서 잡는다. 강퇴 보정의 두 번째 교체에서 그렇다면 「두 번째도 0행」과
   * 같게 다룬다.
   *
   * @throws RoomAccessException {@code room-not-found} · {@code room-ended} · {@code not-a-member}
   * @throws IllegalArgumentException 모르는 사유
   */
  public HostChangeResult changeHostUnlessHostingElsewhere(
      String roomId, UUID newHostId, String reason, long expectedHostVersion) {
    return change(roomId, newHostId, reason, expectedHostVersion, false);
  }

  private HostChangeResult change(
      String roomId,
      UUID newHostId,
      String reason,
      long expectedHostVersion,
      boolean allowHostElsewhere) {
    Objects.requireNonNull(newHostId, "newHostId");
    Objects.requireNonNull(reason, "reason");
    if (!HOST_CHANGE_REASONS.contains(reason)) {
      throw new IllegalArgumentException("unknown host change reason: " + reason);
    }
    UUID roomUid = requireRoomUid(roomId);
    RoomView view =
        lookup
            .find(roomId, "lifecycle")
            .orElseThrow(() -> new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND));
    switch (view) {
      case RoomView.Open open -> {
        // 열린 방 — 아래에서 바꾼다.
      }
      case RoomView.Ended ended -> throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
    }
    if (!redis.isMember(roomId, newHostId) || redis.isKicked(roomId, newHostId)) {
      throw new RoomAccessException(RoomErrorCode.NOT_A_MEMBER);
    }

    Instant now = clock.instant();
    boolean updated = false;
    HostUpdate update =
        writer.changeHost(roomUid, newHostId, expectedHostVersion, now, allowHostElsewhere);
    if (update.outcome() == HostUpdate.Outcome.HOST_ELSEWHERE) {
      return HostChangeResult.hostElsewhere();
    }
    HostScriptResult script;
    if (update.outcome() == HostUpdate.Outcome.CHANGED) {
      updated = true;
      script = runHostScript(roomId, roomUid, newHostId, update.hostVersion());
    } else {
      RoomRow current = requireLive(roomUid);
      script = runHostScript(roomId, roomUid, current.hostUid(), current.hostVersion());
      if (script.outcome() == HostScriptResult.Outcome.NOT_MEMBER) {
        HostUpdate corrected =
            writer.changeHost(roomUid, newHostId, current.hostVersion(), now, allowHostElsewhere);
        if (corrected.outcome() == HostUpdate.Outcome.CHANGED) {
          updated = true;
          script = runHostScript(roomId, roomUid, newHostId, corrected.hostVersion());
        } else {
          RoomRow latest = requireLive(roomUid);
          script = runHostScript(roomId, roomUid, latest.hostUid(), latest.hostVersion());
        }
      }
    }
    if (script.outcome() == HostScriptResult.Outcome.NOT_MEMBER) {
      throw new RoomAccessException(RoomErrorCode.NOT_A_MEMBER);
    }

    HostChangeResult.Outcome outcome =
        updated || script.outcome() == HostScriptResult.Outcome.CHANGED
            ? HostChangeResult.Outcome.CHANGED
            : HostChangeResult.Outcome.SAME;
    events.publishEvent(
        new HostChanged(roomId, script.hostId(), script.hostVersion(), reason, now));
    return new HostChangeResult(outcome, script.hostId(), script.hostVersion());
  }

  /**
   * 사용자들 중 이 방이 아닌 열린 방의 방장 — 위임 처리기가 그 후보를 맨 뒤로 미룬다. RDS 한 번이고, 빈 입력이면 묻지 않는다.
   *
   * <p>방이 끝났거나 없어도 오류 없이 같은 규칙으로 답한다 — 판정은 이어지는 {@link #changeHost}가 한다.
   *
   * @throws RoomAccessException {@code room-not-found} — 방 ID 형식이 틀렸으면
   */
  public Set<UUID> hostsElsewhere(String roomId, Collection<UUID> userIds) {
    return rows.liveHostsAmong(requireRoomUid(roomId), userIds);
  }

  /**
   * RDS 방장 버전이 기대값보다 앞서 있으면 Redis를 RDS 방장에 맞추고 방장 변경 사건을 낸다 — 교체가 RDS에만 커밋되고 스크립트가 실패한 방에서, 넘길 후보가
   * 없어 {@link #changeHost}를 부르지 않는 위임 경로(후보 없음)가 정렬과 위임 기록을 놓치지 않게.
   *
   * @param expectedHostVersion 유예를 시작할 때의 방장 버전
   * @return 맞췄으면 {@code CHANGED}·{@code SAME}과 지금 (방장, 버전). RDS가 기대값 그대로이거나 RDS 방장이 참여자가 아니면(강퇴) 빈
   *     값
   * @throws RoomAccessException {@code room-not-found} · {@code room-ended}
   */
  public Optional<HostChangeResult> alignHostIfAhead(String roomId, long expectedHostVersion) {
    UUID roomUid = requireRoomUid(roomId);
    RoomRow row = requireLive(roomUid);
    if (row.hostVersion() <= expectedHostVersion) {
      return Optional.empty();
    }
    HostScriptResult script = runHostScript(roomId, roomUid, row.hostUid(), row.hostVersion());
    if (script.outcome() == HostScriptResult.Outcome.NOT_MEMBER) {
      return Optional.empty();
    }
    events.publishEvent(
        new HostChanged(
            roomId, script.hostId(), script.hostVersion(), "GRACE_EXPIRED", clock.instant()));
    HostChangeResult.Outcome outcome =
        script.outcome() == HostScriptResult.Outcome.CHANGED
            ? HostChangeResult.Outcome.CHANGED
            : HostChangeResult.Outcome.SAME;
    return Optional.of(new HostChangeResult(outcome, script.hostId(), script.hostVersion()));
  }

  /** 방장 교체 스크립트 — 방 상태가 없으면 되살린 뒤 한 번 더 돌린다. */
  private HostScriptResult runHostScript(
      String roomId, UUID roomUid, UUID hostId, long hostVersion) {
    HostScriptResult result = changeHostScript(roomId, hostId, hostVersion);
    if (result.outcome() != HostScriptResult.Outcome.ABSENT) {
      return result;
    }
    restorer.restore(requireLive(roomUid), "lifecycle");
    result = changeHostScript(roomId, hostId, hostVersion);
    if (result.outcome() == HostScriptResult.Outcome.ABSENT) {
      requireLive(roomUid);
      throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
    }
    return result;
  }

  /**
   * 방장 교체 스크립트를 돌린다. 순간 장애로 끝나면 방 상태를 한 번 다시 읽어, 스크립트가 서버에서는 돌아 이미 (방장, 버전)이 들어가 있으면 교체된 것으로 본다.
   *
   * <p>명령 시간 제한은 클라이언트가 기다리기를 멈출 뿐이라, 멈칫한 Redis가 풀린 뒤 스크립트가 실행될 수 있다. 그때 예외를 그대로 올리면 RDS·Redis는 새
   * 방장인데 방장 변경 사건이 나가지 않아 방송·확인 발행·기록이 모두 빠진다. 다시 읽기도 실패하거나 값이 다르면 원래 예외를 올린다.
   */
  private HostScriptResult changeHostScript(String roomId, UUID hostId, long hostVersion) {
    try {
      return redis.changeHost(roomId, hostId, hostVersion);
    } catch (RuntimeException e) {
      if (!TransientFailures.isTransient(e)) {
        throw e;
      }
      Optional<RoomState> state;
      try {
        state = redis.findState(roomId);
      } catch (RuntimeException reread) {
        e.addSuppressed(reread);
        throw e;
      }
      if (state.isPresent()
          && hostId.equals(state.get().hostId())
          && state.get().hostVersion() == hostVersion) {
        log.atWarn()
            .setMessage("room.host.script-timeout-applied")
            .addKeyValue("roomId", roomId)
            .addKeyValue("hostVersion", hostVersion)
            .log();
        return new HostScriptResult(HostScriptResult.Outcome.CHANGED, hostId, hostVersion);
      }
      throw e;
    }
  }

  private RoomRow requireLive(UUID roomUid) {
    RoomRow row =
        rows.find(roomUid).orElseThrow(() -> new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND));
    if (!row.isLive()) {
      throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
    }
    return row;
  }

  private static UUID requireRoomUid(String roomId) {
    return RoomIds.parse(roomId)
        .orElseThrow(() -> new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND));
  }
}
