package com.yris.cowatch.presence.repository;

import com.yris.cowatch.common.presence.MemberList;
import com.yris.cowatch.presence.config.PresenceProperties;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.RedisZSetCommands.ZAddArgs;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * 접속 상태 Redis 읽기·쓰기 — 키 규약({@link PresenceRedisKeys})과 스크립트({@code
 * resources/redis/presence-*.lua})의 유일한 사용처다. 방장 유예·빈 방 종료 슬라이스도 이 저장소를 부른다.
 *
 * <p>상태를 바꾸는 판정은 전부 스크립트 한 번이다. 시각은 주입 시계의 {@link Instant}를 받고, 마감(시각 + 기간)은 이 저장소가 설정값으로 계산해 넘긴다.
 * 방 도메인의 방 상태 hash·입장 순서는 읽기만 한다. 오류는 {@code DataAccessException} 그대로 던진다.
 */
@Repository
public class PresenceRedisRepository {

  /** 시청자 수 잠금 수명 — 방당 2초에 최대 한 번 발행한다는 계약 값이라 설정이 아니다. */
  static final Duration VIEWER_COUNT_LOCK = Duration.ofSeconds(2);

  private static final int SCAN_COUNT = 1000;

  /** 유예 기록의 원인 값 — 방을 만들 때 건 유예. */
  private static final String CREATED = "created";

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> ADD = script("presence-add", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> REMOVE = script("presence-remove", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> WEB_ADD = script("presence-web-add", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> WEB_REMOVE = script("presence-web-remove", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> DEAD_INSTANCE =
      script("presence-dead-instance", List.class);

  private static final RedisScript<String> HEARTBEAT = script("presence-heartbeat", String.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> GRACE_CLAIM = script("presence-grace-claim", List.class);

  private static final RedisScript<String> HOLD = script("presence-hold", String.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> EMPTY_CLAIM = script("presence-empty-claim", List.class);

  private static final RedisScript<Long> TIMER_DONE = script("presence-timer-done", Long.class);
  private static final RedisScript<Long> TIMER_POSTPONE =
      script("presence-timer-postpone", Long.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> ENSURE_TIMERS =
      script("presence-ensure-timers", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> CANDIDATES = script("presence-candidates", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> HANDOVER_COMPLETE =
      script("presence-handover-complete", List.class);

  private static final RedisScript<String> HOST_ANNOUNCE =
      script("presence-host-announce", String.class);
  private static final RedisScript<String> VC_LOCK = script("presence-vc-lock", String.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> MEMBER_DIFF = script("presence-member-diff", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> MEMBER_SNAPSHOT =
      script("presence-member-snapshot", List.class);

  private static final RedisScript<Long> MEMBER_INIT = script("presence-member-init", Long.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> QUERY_USERS = script("presence-query", List.class);

  private static final RedisScript<Long> QUERY_NUMBER = script("presence-query", Long.class);
  private static final RedisScript<String> PURGE_ROOM = script("presence-purge-room", String.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> ORPHAN_CONNS = script("presence-orphan-conns", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> WEB_ORPHAN_CONNS =
      script("presence-web-orphan-conns", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> STALE_CLAIM = script("presence-stale-claim", List.class);

  private static final RedisScript<Long> STALE_DONE = script("presence-stale-done", Long.class);

  private static final RedisScript<Long> LOCK_RELEASE = script("lock-release", Long.class);

  private final StringRedisTemplate redis;
  private final PresenceProperties properties;

  public PresenceRedisRepository(StringRedisTemplate redis, PresenceProperties properties) {
    this.redis = redis;
    this.properties = properties;
  }

  /** 회원 연결의 (연결, 방) 쌍을 더한다. */
  public AddResult add(
      String roomId, String connectionId, UUID userId, String instanceId, Instant now) {
    return add(roomId, connectionId, userId, false, instanceId, now);
  }

  /**
   * (연결, 방) 쌍을 더한다.
   *
   * @param guest 비회원 토큰의 연결인지 — 비회원은 빈 방을 살리지 않고 방장 후보도 아니다
   */
  public AddResult add(
      String roomId,
      String connectionId,
      UUID userId,
      boolean guest,
      String instanceId,
      Instant now) {
    List<?> result =
        redis.execute(
            ADD,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.conns(roomId),
                PresenceRedisKeys.hostGrace(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.ROOMS,
                PresenceRedisKeys.instanceConns(instanceId),
                PresenceRedisKeys.hostStale(roomId),
                PresenceRedisKeys.webUsers(roomId),
                PresenceRedisKeys.since(roomId),
                PresenceRedisKeys.guests(roomId)),
            roomId,
            connectionId,
            userId.toString(),
            instanceId,
            millis(now),
            millis(now.plus(properties.reserveDelay())),
            guest ? "1" : "0");
    return new AddResult(
        AddResult.Outcome.valueOf(text(result.get(0))),
        flag(result.get(1)),
        number(result.get(2)),
        flag(result.get(3)),
        CREATED.equals(text(result.get(4))));
  }

  /** (연결, 방) 쌍을 뺀다 — 이 서버의 색인에서도 뺀다. */
  public RemoveResult remove(String roomId, String connectionId, String instanceId, Instant now) {
    List<?> result =
        redis.execute(
            REMOVE,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.conns(roomId),
                PresenceRedisKeys.hostGrace(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.instanceConns(instanceId),
                PresenceRedisKeys.hostStale(roomId),
                PresenceRedisKeys.webUsers(roomId),
                PresenceRedisKeys.since(roomId),
                PresenceRedisKeys.guests(roomId)),
            roomId,
            connectionId,
            millis(now.plus(properties.emptyPeriod())),
            millis(now.plus(properties.gracePeriod())),
            millis(now.plus(properties.reserveDelay())));
    return new RemoveResult(
        RemoveResult.Outcome.valueOf(text(result.get(0))),
        flag(result.get(1)),
        number(result.get(2)),
        flag(result.get(3)),
        flag(result.get(4)),
        epoch(result.get(5)));
  }

  /** 채팅 전용 연결의 (연결, 방) 쌍을 채팅 전용 집계에만 더한다 — 확장 연결 집계와 유예·빈 방 원소는 건드리지 않는다. */
  public WebAddResult addWeb(
      String roomId, String connectionId, UUID userId, String instanceId, Instant now) {
    List<?> result =
        redis.execute(
            WEB_ADD,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.webUsers(roomId),
                PresenceRedisKeys.webConns(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.ROOMS,
                PresenceRedisKeys.instanceWebConns(instanceId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.since(roomId)),
            roomId,
            connectionId,
            userId.toString(),
            instanceId,
            millis(now.plus(properties.reserveDelay())),
            millis(now));
    return new WebAddResult(AddResult.Outcome.valueOf(text(result.get(0))), flag(result.get(1)));
  }

  /** 채팅 전용 집계에서 (연결, 방) 쌍을 뺀다 — 이 서버의 채팅 전용 색인에서도 뺀다. 확장 연결의 쌍이면 아무것도 바꾸지 않는다. */
  public WebRemoveResult removeWeb(
      String roomId, String connectionId, String instanceId, Instant now) {
    List<?> result =
        redis.execute(
            WEB_REMOVE,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.webUsers(roomId),
                PresenceRedisKeys.webConns(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.instanceWebConns(instanceId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.since(roomId)),
            roomId,
            connectionId,
            millis(now.plus(properties.reserveDelay())));
    return new WebRemoveResult(
        RemoveResult.Outcome.valueOf(text(result.get(0))),
        flag(result.get(1)),
        epoch(result.get(2)));
  }

  /** 마지막 생존 갱신이 기준보다 오래된 다른 서버의 쌍을 한 조각 지운다 — 끊김 시각은 그 서버의 마지막 갱신이다. */
  public DeadInstanceResult deadInstance(String instanceId, Instant now) {
    return deadInstance(instanceId, now, false, now);
  }

  /** 종료하는 이 서버의 쌍을 살아 있어도 한 조각 지운다 — 끊김 시각은 정지 시각이다. */
  public DeadInstanceResult cleanOwnInstance(String instanceId, Instant stoppedAt) {
    return deadInstance(instanceId, stoppedAt, true, stoppedAt);
  }

  private DeadInstanceResult deadInstance(
      String instanceId, Instant now, boolean force, Instant disconnectedAt) {
    List<?> result =
        redis.execute(
            DEAD_INSTANCE,
            List.of(
                PresenceRedisKeys.INSTANCES,
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.instanceConns(instanceId)),
            instanceId,
            millis(now.minus(properties.heartbeat().deadAfter())),
            force ? "1" : "0",
            millis(disconnectedAt),
            Integer.toString(properties.deadInstance().batch()),
            Long.toString(properties.gracePeriod().toMillis()),
            Long.toString(properties.emptyPeriod().toMillis()),
            millis(now.plus(properties.reserveDelay())),
            PresenceRedisKeys.ROOM_PREFIX,
            PresenceRedisKeys.ROOM_CORE_ROOM_PREFIX);
    return new DeadInstanceResult(
        DeadInstanceResult.Outcome.valueOf(text(result.get(0))),
        (int) number(result.get(1)),
        (int) number(result.get(2)));
  }

  /** 이 서버의 생존 점수를 지금으로 쓴다. */
  public HeartbeatResult heartbeat(String instanceId, Instant now) {
    return HeartbeatResult.valueOf(
        redis.execute(
            HEARTBEAT,
            List.of(PresenceRedisKeys.INSTANCES),
            instanceId,
            millis(now),
            millis(now.minus(properties.heartbeat().rebuildAfter()))));
  }

  /** 유예 원소를 판정한다 — 방 처리 잠금을 잡고 부른다. */
  public GraceClaim graceClaim(String roomId, Instant now) {
    List<?> result =
        redis.execute(
            GRACE_CLAIM,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.hostGrace(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.hostStale(roomId)),
            roomId,
            millis(now));
    GraceClaim.Outcome outcome = GraceClaim.Outcome.valueOf(text(result.get(0)));
    switch (outcome) {
      case EMPTY_FIRST -> {
        return new GraceClaim(
            outcome, null, 0, null, text(result.get(1)), CREATED.equals(text(result.get(2))));
      }
      case HOST_BACK, ROOM_ABSENT -> {
        return new GraceClaim(outcome, null, 0, null, null, CREATED.equals(text(result.get(1))));
      }
      case PROCEED -> {
        String resolveTo = text(result.get(3));
        return new GraceClaim(
            outcome,
            UUID.fromString(text(result.get(1))),
            Long.parseLong(text(result.get(2))),
            resolveTo.isEmpty() ? null : UUID.fromString(resolveTo),
            text(result.get(4)),
            CREATED.equals(text(result.get(5))));
      }
      default -> {
        return GraceClaim.of(outcome);
      }
    }
  }

  /** 위임 처리기가 후보 없음을 돌려준 뒤 보류로 바꾼다 — 그 사이 누가 들어왔으면 원소를 지금으로 다시 넣는다. */
  public HoldResult hold(String roomId, UUID absentHostId, long expectedHostVersion, Instant now) {
    return HoldResult.valueOf(
        redis.execute(
            HOLD,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.hostGrace(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.guests(roomId)),
            roomId,
            absentHostId.toString(),
            Long.toString(expectedHostVersion),
            millis(now)));
  }

  /** 빈 방 원소를 판정한다 — 방 처리 잠금을 잡고 부른다. */
  public EmptyClaim emptyClaim(String roomId, Instant now) {
    List<?> result =
        redis.execute(
            EMPTY_CLAIM,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.guests(roomId)),
            roomId,
            millis(now));
    EmptyClaim.Outcome outcome = EmptyClaim.Outcome.valueOf(text(result.get(0)));
    if (outcome != EmptyClaim.Outcome.PROCEED) {
      return new EmptyClaim(outcome, null, 0);
    }
    return new EmptyClaim(outcome, text(result.get(1)), number(result.get(2)));
  }

  /** 복구 원소를 판정한다 — 방 처리 잠금을 잡고 부른다. 복구 표시는 지우지 않는다. */
  public StaleClaim staleClaim(String roomId, Instant now) {
    List<?> result =
        redis.execute(
            STALE_CLAIM,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.hostStale(roomId),
                PresenceRedisKeys.TIMERS),
            roomId,
            millis(now));
    StaleClaim.Outcome outcome = StaleClaim.Outcome.valueOf(text(result.get(0)));
    if (outcome != StaleClaim.Outcome.PROCEED) {
      return new StaleClaim(outcome, null, null, 0, Collections.emptySortedMap());
    }
    SortedMap<Long, UUID> marks = new TreeMap<>();
    for (int i = 4; i + 1 < result.size(); i += 2) {
      marks.put(Long.parseLong(text(result.get(i))), UUID.fromString(text(result.get(i + 1))));
    }
    String current = text(result.get(2));
    return new StaleClaim(
        outcome,
        text(result.get(1)),
        current.isEmpty() ? null : UUID.fromString(current),
        number(result.get(3)),
        Collections.unmodifiableSortedMap(marks));
  }

  /**
   * 처리한 복구 표시를 정리한다 — 다음 방장을 푼 표시는 지우고, 풀지 못한 표시는 풀 단서(한 칸 위 표시나 그 버전의 유예)가 있을 때만 남긴다. 표시가 더 없으면 복구
   * 원소를 지우고, 단서를 기다리는 표시만 남았으면 원소를 {@code retryAt}으로 옮긴다.
   *
   * @param marks 처리한 표시 — 유예 버전 → 부재 방장
   * @param unresolved 그중 다음 방장을 풀지 못한 표시의 유예 버전
   * @return 남은 표시 수
   */
  public long staleDone(
      String roomId, Map<Long, UUID> marks, Set<Long> unresolved, Instant retryAt) {
    List<String> args = new ArrayList<>(2 + marks.size() * 3);
    args.add(roomId);
    args.add(millis(retryAt));
    marks.forEach(
        (version, absent) -> {
          args.add(Long.toString(version));
          args.add(absent.toString());
          args.add(unresolved.contains(version) ? "0" : "1");
        });
    return redis.execute(
        STALE_DONE,
        List.of(
            PresenceRedisKeys.hostStale(roomId),
            PresenceRedisKeys.TIMERS,
            PresenceRedisKeys.hostGrace(roomId)),
        args.toArray());
  }

  /** 원소를 지운다 — 점수가 읽었을 때 그대로일 때만. */
  public boolean timerDone(TimerKind kind, String roomId, String readScore) {
    return redis.execute(
            TIMER_DONE, List.of(PresenceRedisKeys.TIMERS), kind.member(roomId), readScore)
        == 1L;
  }

  /** 원소를 새 시각으로 옮긴다 — 점수가 읽었을 때 그대로일 때만. */
  public boolean timerPostpone(TimerKind kind, String roomId, String readScore, Instant due) {
    return redis.execute(
            TIMER_POSTPONE,
            List.of(PresenceRedisKeys.TIMERS),
            kind.member(roomId),
            readScore,
            millis(due))
        == 1L;
  }

  /** 한 방의 원소 셋을 지운다(무조건). */
  public void removeTimers(String roomId) {
    redis
        .opsForZSet()
        .remove(
            PresenceRedisKeys.TIMERS,
            TimerKind.GRACE.member(roomId),
            TimerKind.EMPTY.member(roomId),
            TimerKind.VC.member(roomId));
  }

  /** 방의 지금 상태에 맞게 빈 방·유예 원소를 건다. 마감은 {@code now} + 기간이다. */
  public EnsureResult ensureTimers(String roomId, Instant now) {
    return ensureTimers(roomId, now, "");
  }

  /** 새 방의 빈 방·유예 원소를 건다 — 새로 거는 유예에 방을 만들 때 건 것이라고 적는다. 마감은 {@code now} + 기간이다. */
  public EnsureResult ensureTimersForCreatedRoom(String roomId, Instant now) {
    return ensureTimers(roomId, now, CREATED);
  }

  private EnsureResult ensureTimers(String roomId, Instant now, String graceCause) {
    List<?> result =
        redis.execute(
            ENSURE_TIMERS,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.hostGrace(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.ROOMS,
                PresenceRedisKeys.hostStale(roomId),
                PresenceRedisKeys.guests(roomId)),
            roomId,
            millis(now.plus(properties.emptyPeriod())),
            millis(now.plus(properties.gracePeriod())),
            millis(now),
            graceCause);
    return new EnsureResult(
        "ABSENT".equals(text(result.get(0))), flag(result.get(1)), flag(result.get(2)));
  }

  /**
   * 위임 후보를 읽는다 — 접속 중인 후보 전부를 입장 순으로. 쓰지 않는다.
   *
   * @param resolveTo 보류 해소 대상. 없으면 null
   */
  public CandidateRead candidates(String roomId, UUID absentHostId, UUID resolveTo) {
    List<?> result =
        redis.execute(
            CANDIDATES,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.joinOrder(roomId),
                PresenceRedisKeys.guests(roomId)),
            absentHostId.toString(),
            resolveTo == null ? "" : resolveTo.toString());
    List<Candidate> candidates = new ArrayList<>();
    List<?> picked = (List<?>) result.get(3);
    for (int i = 0; i + 1 < picked.size(); i += 2) {
      candidates.add(
          new Candidate(
              UUID.fromString(text(picked.get(i))),
              (long) Double.parseDouble(text(picked.get(i + 1)))));
    }
    return new CandidateRead(
        "ROOM_ABSENT".equals(text(result.get(0))),
        number(result.get(1)),
        flag(result.get(2)),
        List.copyOf(candidates));
  }

  /** 방장 교체 뒤 옛 유예 기록·그 복구 표시를 지우고, 새 방장의 연결이 없으면 새 유예를 건다. 앞선 버전의 복구 표시가 기다리면 옛 유예를 표시로 남긴다. */
  public HandoverResult handoverComplete(
      String roomId, UUID absentHostId, long expectedHostVersion, Instant now) {
    List<?> result =
        redis.execute(
            HANDOVER_COMPLETE,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.hostGrace(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.hostStale(roomId)),
            roomId,
            absentHostId.toString(),
            Long.toString(expectedHostVersion),
            millis(now.plus(properties.gracePeriod())),
            millis(now));
    return new HandoverResult(number(result.get(0)), flag(result.get(1)));
  }

  /** 같은 방장 버전의 방장 변경 방송을 한 번만 허락한다. */
  public AnnounceResult hostAnnounce(String roomId, long hostVersion) {
    return AnnounceResult.valueOf(
        redis.execute(
            HOST_ANNOUNCE,
            List.of(PresenceRedisKeys.roomInfo(roomId), PresenceRedisKeys.memberVersion(roomId)),
            Long.toString(hostVersion)));
  }

  /** 시청자 수 잠금을 잡는다. 못 잡으면 확인 발행을 잠금이 풀릴 때로 미룬다. */
  public VcLockResult viewerCountLock(String roomId, String instanceId, Instant now) {
    return VcLockResult.valueOf(
        redis.execute(
            VC_LOCK,
            List.of(PresenceRedisKeys.viewerCountLock(roomId), PresenceRedisKeys.TIMERS),
            roomId,
            instanceId,
            millis(now),
            Long.toString(VIEWER_COUNT_LOCK.toMillis())));
  }

  /** 참여자 변화분을 구하고, 바뀌었으면 발행 집합·목록 버전을 올린다 — 시청자 수 잠금을 잡고 부른다. */
  public MemberDiff memberDiff(String roomId, Instant now) {
    List<?> result =
        redis.execute(
            MEMBER_DIFF,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.published(roomId),
                PresenceRedisKeys.memberVersion(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.webUsers(roomId)),
            roomId,
            millis(now),
            millis(now.plus(VIEWER_COUNT_LOCK)));
    MemberDiff.Outcome outcome = MemberDiff.Outcome.valueOf(text(result.get(0)));
    String host = text(result.get(3));
    return new MemberDiff(
        outcome,
        number(result.get(1)),
        number(result.get(2)),
        host.isEmpty() ? null : UUID.fromString(host),
        number(result.get(4)),
        uuids((List<?>) result.get(5)),
        uuids((List<?>) result.get(6)),
        epoch(result.get(7)));
  }

  /**
   * @return 지금 목록 버전. 버전이 없으면 null — 발행 직전에 변화분이 만든 버전과 같은지 본다
   */
  public Long currentMemberVersion(String roomId) {
    Object version = redis.opsForHash().get(PresenceRedisKeys.memberVersion(roomId), "version");
    return version == null ? null : Long.parseLong(version.toString());
  }

  /** 발행 집합과 그 버전을 한 번에 읽는다. */
  public MemberList memberSnapshot(String roomId) {
    List<?> result =
        redis.execute(
            MEMBER_SNAPSHOT,
            List.of(PresenceRedisKeys.published(roomId), PresenceRedisKeys.memberVersion(roomId)));
    return new MemberList(number(result.get(0)), Set.copyOf(uuids((List<?>) result.get(1))));
  }

  /** 새 방의 목록 버전 0과 방장 버전을 없을 때만 적는다. */
  public boolean memberInit(String roomId, long hostVersion) {
    return redis.execute(
            MEMBER_INIT,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.memberVersion(roomId),
                PresenceRedisKeys.ROOMS),
            roomId,
            Long.toString(hostVersion))
        == 1L;
  }

  /**
   * @return 접속 사용자 — 확장 연결과 채팅 전용 연결의 합집합. 방 상태가 없으면 빈 집합
   */
  public Set<UUID> connectedUsers(String roomId) {
    List<?> users = redis.execute(QUERY_USERS, queryKeys(roomId), "users", "");
    return Set.copyOf(uuids(users));
  }

  /**
   * @return 접속 사용자 수 — 확장 연결과 채팅 전용 연결의 합집합 크기. 방 상태가 없으면 0
   */
  public long viewerCount(String roomId) {
    return redis.execute(QUERY_NUMBER, queryKeys(roomId), "count", "");
  }

  /**
   * @return 그 사용자가 확장 연결이나 채팅 전용 연결로 접속 중인지. 방 상태가 없으면 false
   */
  public boolean isConnected(String roomId, UUID userId) {
    return redis.execute(QUERY_NUMBER, queryKeys(roomId), "user", userId.toString()) == 1L;
  }

  /**
   * @return 빈 방 원소의 마감 — 확장으로 연결한 회원이 없어 곧 끝나는 방이면 그 시각, 아니면 빈 값
   */
  public Optional<Instant> closingAt(String roomId) {
    Double score =
        redis.opsForZSet().score(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(roomId));
    return score == null ? Optional.empty() : Optional.of(Instant.ofEpochMilli(score.longValue()));
  }

  private static List<String> queryKeys(String roomId) {
    return List.of(
        PresenceRedisKeys.roomInfo(roomId),
        PresenceRedisKeys.users(roomId),
        PresenceRedisKeys.webUsers(roomId));
  }

  /** 끝난 방의 접속 상태 키·원소·색인을 지운다. 방이 다시 열려 있으면 건너뛴다. */
  public PurgeResult purgeRoom(String roomId) {
    return PurgeResult.valueOf(
        redis.execute(
            PURGE_ROOM,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.conns(roomId),
                PresenceRedisKeys.hostGrace(roomId),
                PresenceRedisKeys.published(roomId),
                PresenceRedisKeys.memberVersion(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.ROOMS,
                PresenceRedisKeys.hostStale(roomId),
                PresenceRedisKeys.webUsers(roomId),
                PresenceRedisKeys.webConns(roomId),
                PresenceRedisKeys.since(roomId),
                PresenceRedisKeys.guests(roomId)),
            roomId,
            PresenceRedisKeys.INSTANCE_PREFIX));
  }

  /**
   * @return 접속 상태 키가 있는 방 ID
   */
  public Set<String> roomIndex() {
    Set<String> rooms = redis.opsForSet().members(PresenceRedisKeys.ROOMS);
    return rooms == null ? Set.of() : Set.copyOf(rooms);
  }

  /** 그 방 conns 중 생존 점수가 없는 서버의 쌍을 지운다. 마감은 {@code now} + 기간이다. */
  public OrphanResult removeOrphanConns(String roomId, Instant now) {
    List<?> result =
        redis.execute(
            ORPHAN_CONNS,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.users(roomId),
                PresenceRedisKeys.conns(roomId),
                PresenceRedisKeys.hostGrace(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.INSTANCES,
                PresenceRedisKeys.hostStale(roomId),
                PresenceRedisKeys.guests(roomId)),
            roomId,
            millis(now.plus(properties.emptyPeriod())),
            millis(now.plus(properties.gracePeriod())),
            millis(now.plus(properties.reserveDelay())),
            PresenceRedisKeys.INSTANCE_PREFIX);
    return new OrphanResult(
        "ABSENT".equals(text(result.get(0))), (int) number(result.get(1)), flag(result.get(2)));
  }

  /** 그 방 web-conns 중 생존 점수가 없는 서버의 채팅 전용 쌍을 지운다 — 유예는 걸지 않는다. */
  public OrphanResult removeOrphanWebConns(String roomId, Instant now) {
    List<?> result =
        redis.execute(
            WEB_ORPHAN_CONNS,
            List.of(
                PresenceRedisKeys.roomInfo(roomId),
                PresenceRedisKeys.webUsers(roomId),
                PresenceRedisKeys.webConns(roomId),
                PresenceRedisKeys.TIMERS,
                PresenceRedisKeys.INSTANCES),
            roomId,
            millis(now.plus(properties.reserveDelay())),
            PresenceRedisKeys.INSTANCE_PREFIX);
    return new OrphanResult("ABSENT".equals(text(result.get(0))), (int) number(result.get(1)));
  }

  /**
   * @return 마감이 지난 원소(점수 오름차순, 최대 {@code limit}개). 모르는 모양의 원소는 건너뛴다
   */
  public List<DueTimer> dueTimers(Instant now, int limit) {
    Set<TypedTuple<String>> due =
        redis
            .opsForZSet()
            .rangeByScoreWithScores(
                PresenceRedisKeys.TIMERS, Double.NEGATIVE_INFINITY, now.toEpochMilli(), 0, limit);
    List<DueTimer> timers = new ArrayList<>();
    if (due != null) {
      for (TypedTuple<String> tuple : due) {
        if (tuple.getValue() != null && tuple.getScore() != null) {
          TimerKind.parse(tuple.getValue(), Long.toString(tuple.getScore().longValue()))
              .ifPresent(timers::add);
        }
      }
    }
    return timers;
  }

  /**
   * @return 마지막 생존 갱신이 죽은 서버 기준보다 오래된 서버(자기 포함)
   */
  public Set<String> staleInstances(Instant now) {
    long cutoff = now.minus(properties.heartbeat().deadAfter()).toEpochMilli();
    Set<String> stale =
        redis
            .opsForZSet()
            .rangeByScore(PresenceRedisKeys.INSTANCES, Double.NEGATIVE_INFINITY, cutoff - 1);
    return stale == null ? Set.of() : new LinkedHashSet<>(stale);
  }

  /**
   * @return 그 서버 색인의 쌍({@code roomId|connectionId}) — 1,000개씩 훑어 모은다
   */
  public Set<InstancePair> instancePairs(String instanceId) {
    return scanPairs(PresenceRedisKeys.instanceConns(instanceId));
  }

  /**
   * @return 그 서버 채팅 전용 색인의 쌍({@code roomId|connectionId}) — 1,000개씩 훑어 모은다
   */
  public Set<InstancePair> instanceWebPairs(String instanceId) {
    return scanPairs(PresenceRedisKeys.instanceWebConns(instanceId));
  }

  private Set<InstancePair> scanPairs(String key) {
    Set<InstancePair> pairs = new HashSet<>();
    try (Cursor<String> cursor =
        redis.opsForSet().scan(key, ScanOptions.scanOptions().count(SCAN_COUNT).build())) {
      cursor.forEachRemaining(value -> pairs.add(InstancePair.parse(value)));
    }
    return pairs;
  }

  /** 확인 발행을 예약한다 — 지금 + 예약 지연. 더 늦은 원소가 있으면 그대로 둔다. */
  public void reserveViewerCount(String roomId, Instant now) {
    byte[] key = PresenceRedisKeys.TIMERS.getBytes(StandardCharsets.UTF_8);
    byte[] member = TimerKind.VC.member(roomId).getBytes(StandardCharsets.UTF_8);
    double due = now.plus(properties.reserveDelay()).toEpochMilli();
    redis.execute(
        (RedisCallback<Boolean>)
            connection -> connection.zSetCommands().zAdd(key, due, member, ZAddArgs.empty().gt()));
  }

  /**
   * 소유 토큰으로 잠금을 잡는다({@code SET NX PX}). 방 처리 잠금과 1분 대조 잠금이 함께 쓴다.
   *
   * @return 잡았으면 true
   */
  public boolean tryLock(String key, String token, Duration ttl) {
    return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, ttl));
  }

  /**
   * 소유 토큰이 같을 때만 잠금을 푼다.
   *
   * @return 풀었으면 true
   */
  public boolean releaseLock(String key, String token) {
    return redis.execute(LOCK_RELEASE, List.of(key), token) == 1L;
  }

  private static String millis(Instant instant) {
    return Long.toString(instant.toEpochMilli());
  }

  private static String text(Object value) {
    return value == null ? "" : value.toString();
  }

  private static long number(Object value) {
    if (value instanceof Number number) {
      return number.longValue();
    }
    String text = text(value);
    return text.isEmpty() ? 0 : Long.parseLong(text);
  }

  /** 스크립트가 돌려준 epoch ms — 0이면 없음(null). */
  private static Instant epoch(Object value) {
    long millis = number(value);
    return millis == 0 ? null : Instant.ofEpochMilli(millis);
  }

  private static boolean flag(Object value) {
    return number(value) == 1;
  }

  private static List<UUID> uuids(List<?> values) {
    List<UUID> ids = new ArrayList<>(values.size());
    for (Object value : values) {
      ids.add(UUID.fromString(text(value)));
    }
    return List.copyOf(ids);
  }

  private static <T> RedisScript<T> script(String name, Class<T> resultType) {
    DefaultRedisScript<T> script = new DefaultRedisScript<>();
    script.setLocation(new ClassPathResource("redis/" + name + ".lua"));
    script.setResultType(resultType);
    return script;
  }
}
