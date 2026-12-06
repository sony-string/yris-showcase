package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.record.RoomRecordSubmitter;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.dto.HandoverRecord;
import com.yris.cowatch.presence.repository.Candidate;
import com.yris.cowatch.presence.repository.CandidateRead;
import com.yris.cowatch.presence.repository.HandoverResult;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.room.dto.interdomain.result.HostChangeResult;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.event.Level;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 유예가 끝난 방의 방장 위임 — 접속 상태 스윕이 방 처리 잠금 안에서 스윕 스레드로 부른다. 새 스레드·트랜잭션을 열지 않고, 예상한 실패는 결과로 돌려준다.
 *
 * <ol>
 *   <li>후보 읽기 한 번(접속 중인 후보 전부) — 방 상태가 없으면 방 찾기로 되살려 한 번 더 읽는다. 비회원은 방장이 되지 않아 후보 읽기가 처음부터 뺀다 (확장
 *       연결 때 토큰 종류로 남긴 비회원 표시)
 *   <li>부재 방장이 접속해 있으면 교체하지 않는다
 *   <li>후보 순서: 보류 해소 대상(접속 중이고 입장 순서에 있을 때) → 입장 순. 입장 점수가 같은 후보끼리는 주입한 난수로 섞는다
 *   <li>다른 열린 방의 방장을 RDS 한 번으로 가려 그 순서 그대로 맨 뒤로 미룬다 — 두 방의 방장은 다른 후보가 없을 때만 생긴다
 *   <li>한 처리에 최대 {@code handover.max-attempts}명까지 유예 시작 버전을 기대값으로 방장 교체 — 앞쪽 후보는 그 사이 다른 방의 방장이 됐으면
 *       바꾸지 않는 교체로, 맨 뒤로 미룬 후보는 그대로 바꾸는 교체로 부른다. 앞쪽 후보가 그 사이 다른 방의 방장이 됐으면 맨 뒤로 보내고, 참여자가 아니면 다음
 *       후보, 방이 끝났거나 없으면 멈추고 끝남, 그 밖 예외는 멈추고 다시
 *   <li>교체가 돌아오면 위임 기록 조건을 보고 기록을 먼저 제출한 뒤(위임 완료 스크립트가 실패해도 기록을 잃지 않게) 위임 완료 스크립트를 부른다
 * </ol>
 *
 * <p>위임 기록 조건은 「돌려받은 버전이 유예 시작 버전보다 크고 돌려받은 방장이 부재 방장이 아님」 하나다. 방장 버전은 유예 위임만 올리므로 유예 시작 뒤 오른 버전은 이
 * 유예의 위임이다 — 앞선 처리가 교체를 반영하고 기록 전에 실패했거나, 강퇴 보정으로 버전이 둘 올랐거나, 돌려받은 방장이 이번 후보가 아니어도 기록한다. 같은 버전이 두 번
 * 제출돼도 테이블이 한 행으로 막는다.
 */
@Slf4j
@Component
public class HostDelegation implements HostDelegationHandler {

  static final String REASON = "GRACE_EXPIRED";

  private final PresenceRedisRepository repository;
  private final RoomLifecycle lifecycle;
  private final RoomAccess rooms;
  private final RoomRecordSubmitter records;
  private final PresenceMetrics metrics;
  private final PresenceProperties properties;
  private final RandomGenerator random;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public HostDelegation(
      PresenceRedisRepository repository,
      RoomLifecycle lifecycle,
      RoomAccess rooms,
      RoomRecordSubmitter records,
      PresenceMetrics metrics,
      PresenceProperties properties,
      RandomGenerator random,
      ApplicationEventPublisher events,
      Clock clock) {
    this.repository = repository;
    this.lifecycle = lifecycle;
    this.rooms = rooms;
    this.records = records;
    this.metrics = metrics;
    this.properties = properties;
    this.random = random;
    this.events = events;
    this.clock = clock;
  }

  @Override
  public DelegationOutcome onGraceExpired(GraceExpiry expiry) {
    Attempt attempt = new Attempt(expiry);
    DelegationOutcome outcome = delegate(expiry, attempt);
    attempt.finish(outcome);
    return outcome;
  }

  /**
   * 지금 방장과 어긋나 지워진 유예들 — 그 유예의 위임이 반영됐는데 교체 뒤 처리(방장 변경 사건·기록)가 빠졌을 수 있어 잇는다.
   *
   * <p>위임 기록은 유예마다 바로 다음 버전의 방장을 알고 그 방장이 부재 방장이 아닐 때만, 유예 버전 + 1로 낸다: 방장 교체는 유예 위임만 버전을 올리므로 그 한
   * 칸은 이 유예의 위임이고 이전 방장은 부재 방장이다. 사이에 모르는 교체가 있으면(강퇴 보정·표시 없는 교체) 틀린 행을 만들지 않도록 기록하지 않는다. 같은 (방,
   * 버전)의 기록은 테이블이 한 행으로 막는다.
   *
   * <p>그 뒤 지금 (방장, 버전)으로 방장 변경 사건을 한 번 다시 낸다 — 방송은 선점 스크립트가 같은 버전을 거르고, 다른 리스너도 같은 사건을 다시 받아도 결과가
   * 같다. 방 상태가 없으면 아무것도 하지 않는다.
   */
  @Override
  public void onStaleGrace(StaleGrace stale) {
    if (stale.currentHostId() == null) {
      return;
    }
    Instant now = clock.instant();
    int recorded = 0;
    for (StaleGrace.Mark mark : stale.marks()) {
      if (mark.successorHostId() != null && !mark.successorHostId().equals(mark.absentHostId())) {
        records.submit(
            new HandoverRecord(
                stale.roomId(),
                mark.absentHostId(),
                mark.successorHostId(),
                mark.graceHostVersion() + 1,
                REASON,
                now));
        recorded++;
      }
    }
    events.publishEvent(
        new HostChanged(
            stale.roomId(), stale.currentHostId(), stale.currentHostVersion(), REASON, now));
    log.atInfo()
        .setMessage("presence.handover.recovered")
        .addKeyValue("roomId", stale.roomId())
        .addKeyValue("newHostId", stale.currentHostId())
        .addKeyValue("hostVersion", stale.currentHostVersion())
        .addKeyValue("marks", stale.marks().size())
        .addKeyValue("recorded", recorded)
        .log();
  }

  private DelegationOutcome delegate(GraceExpiry expiry, Attempt attempt) {
    int limit = properties.handover().maxAttempts();
    CandidateRead read;
    try {
      read = candidates(expiry);
      if (read.roomAbsent()) {
        Optional<RoomSnapshot> room = rooms.find(expiry.roomId());
        if (room.isEmpty() || room.get().status() == RoomStatus.ENDED) {
          return DelegationOutcome.ROOM_ENDED;
        }
        read = candidates(expiry);
        if (read.roomAbsent()) {
          return DelegationOutcome.RETRY;
        }
      }
    } catch (RuntimeException e) {
      attempt.error = e;
      return DelegationOutcome.RETRY;
    }
    if (read.absentHostConnections() > 0) {
      return DelegationOutcome.HOST_BACK;
    }
    List<UUID> order = new ArrayList<>();
    if (expiry.resolveTo() != null && read.resolveToConnected()) {
      order.add(expiry.resolveTo());
    }
    order.addAll(shuffleTies(read.candidates(), random));
    if (order.isEmpty()) {
      return withoutCandidate(expiry, attempt);
    }
    Set<UUID> elsewhere;
    try {
      elsewhere = lifecycle.hostsElsewhere(expiry.roomId(), order);
    } catch (RuntimeException e) {
      attempt.error = e;
      return DelegationOutcome.RETRY;
    }
    attempt.deferred = elsewhere.size();
    // 앞쪽은 다른 방의 방장이 아닌 후보(그 사이 다른 방의 방장이 됐으면 바꾸지 않는 교체), 맨 뒤는 다른 방의 방장(그대로 바꾸는 교체).
    List<Turn> turns = new ArrayList<>(order.size());
    for (UUID candidate : order) {
      if (!elsewhere.contains(candidate)) {
        turns.add(new Turn(candidate, false));
      }
    }
    for (UUID candidate : order) {
      if (elsewhere.contains(candidate)) {
        turns.add(new Turn(candidate, true));
      }
    }
    for (int i = 0; i < turns.size(); i++) {
      if (attempt.tried == limit) {
        break;
      }
      attempt.tried++;
      Turn turn = turns.get(i);
      HostChangeResult result;
      try {
        result = change(expiry, turn);
      } catch (RoomAccessException e) {
        if (e.errorCode() == RoomErrorCode.NOT_A_MEMBER) {
          continue;
        }
        if (e.errorCode() == RoomErrorCode.ROOM_ENDED
            || e.errorCode() == RoomErrorCode.ROOM_NOT_FOUND) {
          return DelegationOutcome.ROOM_ENDED;
        }
        attempt.error = e;
        return DelegationOutcome.RETRY;
      } catch (RuntimeException e) {
        attempt.error = e;
        return DelegationOutcome.RETRY;
      }
      if (result.outcome() == HostChangeResult.Outcome.HOST_ELSEWHERE) {
        // 가린 뒤 그 사이 다른 방의 방장이 됐다 — 아무것도 바뀌지 않았다. 다른 후보가 없으면 그때 넘긴다.
        attempt.deferred++;
        turns.add(new Turn(turn.userId(), true));
        continue;
      }
      attempt.newHostElsewhere = turn.hostElsewhere() && turn.userId().equals(result.hostId());
      return complete(expiry, result, attempt);
    }
    attempt.exhausted = true;
    return DelegationOutcome.RETRY;
  }

  /**
   * 넘길 후보가 없다 — 그래도 RDS 방장 버전이 유예 시작 버전보다 앞서 있으면(앞선 처리의 교체가 RDS에만 커밋됐으면) Redis를 RDS에 맞춰 그 위임을
   * 마무리한다. 교체를 부르지 않는 이 경로가 정렬을 건너뛰면 Redis는 부재 방장, RDS는 새 방장으로 갈라진 채 위임 기록이 빠진다.
   */
  private DelegationOutcome withoutCandidate(GraceExpiry expiry, Attempt attempt) {
    Optional<HostChangeResult> aligned;
    try {
      aligned = lifecycle.alignHostIfAhead(expiry.roomId(), expiry.expectedHostVersion());
    } catch (RoomAccessException e) {
      if (e.errorCode() == RoomErrorCode.ROOM_ENDED
          || e.errorCode() == RoomErrorCode.ROOM_NOT_FOUND) {
        return DelegationOutcome.ROOM_ENDED;
      }
      attempt.error = e;
      return DelegationOutcome.RETRY;
    } catch (RuntimeException e) {
      attempt.error = e;
      return DelegationOutcome.RETRY;
    }
    if (aligned.isPresent()) {
      return complete(expiry, aligned.get(), attempt);
    }
    return DelegationOutcome.NO_CANDIDATE;
  }

  private HostChangeResult change(GraceExpiry expiry, Turn turn) {
    if (turn.hostElsewhere()) {
      return lifecycle.changeHost(
          expiry.roomId(), turn.userId(), REASON, expiry.expectedHostVersion());
    }
    return lifecycle.changeHostUnlessHostingElsewhere(
        expiry.roomId(), turn.userId(), REASON, expiry.expectedHostVersion());
  }

  /** 교체할 후보 하나 — {@code hostElsewhere}면 다른 열린 방의 방장이라 맨 뒤로 미룬 후보다. */
  private record Turn(UUID userId, boolean hostElsewhere) {}

  private CandidateRead candidates(GraceExpiry expiry) {
    return repository.candidates(expiry.roomId(), expiry.absentHostId(), expiry.resolveTo());
  }

  private DelegationOutcome complete(GraceExpiry expiry, HostChangeResult result, Attempt attempt) {
    Instant at = clock.instant();
    attempt.newHostId = result.hostId();
    attempt.hostVersion = result.hostVersion();
    if (result.hostVersion() > expiry.expectedHostVersion()
        && !result.hostId().equals(expiry.absentHostId())) {
      records.submit(
          new HandoverRecord(
              expiry.roomId(),
              expiry.absentHostId(),
              result.hostId(),
              result.hostVersion(),
              REASON,
              at));
    }
    HandoverResult done;
    try {
      done =
          repository.handoverComplete(
              expiry.roomId(),
              expiry.absentHostId(),
              expiry.expectedHostVersion(),
              clock.instant());
    } catch (RuntimeException e) {
      attempt.error = e;
      attempt.completionFailed = true;
      return DelegationOutcome.RETRY;
    }
    metrics.graceStarted(false, done.graceStarted() ? 1 : 0);
    attempt.previousHostConnections = done.absentHostConnections();
    if (done.absentHostConnections() > 0) {
      metrics.handoverPreviousHostConnected();
    }
    return DelegationOutcome.DELEGATED;
  }

  /**
   * 입장 점수 오름차순 후보를 같은 점수끼리 묶어 각 묶음 안을 섞는다. 묶음 순서는 그대로다.
   *
   * @param candidates 입장 점수 오름차순
   */
  static List<UUID> shuffleTies(List<Candidate> candidates, RandomGenerator random) {
    List<UUID> ordered = new ArrayList<>(candidates.size());
    int start = 0;
    while (start < candidates.size()) {
      int end = start + 1;
      while (end < candidates.size()
          && candidates.get(end).joinScore() == candidates.get(start).joinScore()) {
        end++;
      }
      List<UUID> tie = new ArrayList<>(end - start);
      for (int i = start; i < end; i++) {
        tie.add(candidates.get(i).userId());
      }
      for (int i = tie.size() - 1; i > 0; i--) {
        int j = random.nextInt(i + 1);
        UUID swap = tie.get(i);
        tie.set(i, tie.get(j));
        tie.set(j, swap);
      }
      ordered.addAll(tie);
      start = end;
    }
    return ordered;
  }

  /** 처리 한 번의 관측 값 — 끝날 때 INFO(시도 상한 초과는 WARN) 한 줄과 결과 지표를 남긴다. */
  private final class Attempt {

    private final GraceExpiry expiry;
    private int tried;
    private UUID newHostId;
    private Long hostVersion;
    private Long previousHostConnections;
    private int deferred;
    private boolean newHostElsewhere;
    private boolean exhausted;
    private boolean completionFailed;
    private RuntimeException error;

    private Attempt(GraceExpiry expiry) {
      this.expiry = expiry;
    }

    private void finish(DelegationOutcome outcome) {
      String result = tag(outcome);
      metrics.handover(result);
      var event =
          log.atLevel(exhausted || completionFailed ? Level.WARN : Level.INFO)
              .setMessage("presence.handover")
              .addKeyValue("roomId", expiry.roomId())
              .addKeyValue("previousHostId", expiry.absentHostId())
              .addKeyValue("newHostId", newHostId)
              .addKeyValue(
                  "hostVersion", hostVersion == null ? expiry.expectedHostVersion() : hostVersion)
              .addKeyValue("result", result)
              .addKeyValue("tried", tried)
              .addKeyValue("deferred", deferred)
              .addKeyValue("newHostElsewhere", newHostElsewhere)
              .addKeyValue("previousHostConnections", previousHostConnections);
      if (error != null) {
        event = event.addKeyValue("error", error.getClass().getName());
      }
      event.log();
    }
  }

  private static String tag(DelegationOutcome outcome) {
    return switch (outcome) {
      case DELEGATED -> "delegated";
      case NO_CANDIDATE -> "no-candidate";
      case HOST_BACK -> "host-back";
      case ROOM_ENDED -> "ended";
      case RETRY -> "retry";
    };
  }
}
