package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAuditResult;
import com.yris.cowatch.common.room.RoomAuditStatus;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * 방 도메인의 Redis 읽기·쓰기 — 키 규약({@link RoomRedisKeys})과 스크립트({@code resources/redis/})의 유일한 사용처다.
 *
 * <p>판정이 필요한 쓰기(생성·복구·입장·종료·방장 교체·시청자 수·잠금 해제)는 전부 스크립트 한 번이다. Redis가 스크립트를 순서대로 실행하므로 강퇴·종료와 입장이
 * 어느 순서로 겹쳐도 판정이 하나로 수렴한다.
 */
@Repository
public class RoomRedisRepository {

  private static final RedisScript<String> CREATE = script("room-create", String.class);
  private static final RedisScript<String> RESTORE = script("room-restore", String.class);
  private static final RedisScript<String> JOIN = script("room-join", String.class);
  private static final RedisScript<String> KICK = script("room-kick", String.class);
  private static final RedisScript<Long> ATTEMPT_RESERVE =
      script("join-attempt-reserve", Long.class);
  private static final RedisScript<Long> ATTEMPT_RELEASE =
      script("join-attempt-release", Long.class);
  private static final RedisScript<String> END = script("room-end", String.class);
  private static final RedisScript<String> VIEWERS = script("lobby-viewers", String.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> CHANGE_HOST = script("room-change-host", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> AUDIT = script("room-audit", List.class);

  private static final RedisScript<Long> LOCK_RELEASE = script("lock-release", Long.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> LOBBY_PAGE = script("lobby-page", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> LOBBY_SCAN = script("lobby-scan", List.class);

  private static final RedisScript<String> SUMMARY_PATCH =
      script("lobby-summary-patch", String.class);
  private static final RedisScript<String> SUMMARY_UNSCHEDULE =
      script("lobby-summary-unschedule", String.class);

  private static final RedisScript<String> SUMMARY_RESTORE =
      script("lobby-summary-restore", String.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> ORPHAN_SWEEP = script("lobby-orphan-sweep", List.class);

  /** 시청자 점수 = 시청자 수 × 10^7 + 일련번호 나머지. 몫이 곧 시청자 수다. */
  static final double VIEWER_SCORE_UNIT = 10_000_000d;

  private final StringRedisTemplate redis;
  private final JsonMapper jsonMapper;

  public RoomRedisRepository(StringRedisTemplate redis, JsonMapper jsonMapper) {
    this.redis = redis;
    this.jsonMapper = jsonMapper;
  }

  /**
   * 방 상태가 없을 때만 방을 쓴다.
   *
   * @param joinCodeHash 입장 코드 해시 — 비번방만, 공개방은 null
   * @return 썼으면 true, 이미 있었으면(먼저 되살아났으면) false
   */
  public boolean create(RoomState state, RoomSummary summary, String joinCodeHash) {
    Object[] args =
        Stream.concat(
                Stream.of(roomArgs(state, summary)),
                Stream.of(orEmpty(joinCodeHash), state.provider().name()))
            .toArray();
    String result = redis.execute(CREATE, roomKeys(state), args);
    return "CREATED".equals(result);
  }

  /**
   * 방 상태가 없을 때만 RDS 값으로 방을 되살린다.
   *
   * @param state RDS 방 행의 값
   * @param summary 로비 요약
   * @param members 강퇴되지 않은 참여자
   * @param kicked 강퇴된 참여자
   * @param joinOrder 강퇴되지 않은 참여자의 첫 입장 시각(epoch ms)
   * @param joinCodeHash RDS의 입장 코드 해시 — 비번방만, 공개방은 null
   * @return 되살렸으면 true, 이미 있었으면 false
   */
  public boolean restore(
      RoomState state,
      RoomSummary summary,
      Collection<UUID> members,
      Collection<UUID> kicked,
      Map<UUID, Long> joinOrder,
      String joinCodeHash) {
    List<String> keys = new ArrayList<>(roomKeys(state));
    keys.add(RoomRedisKeys.kicked(state.roomId()));
    List<Object> joinEntries =
        joinOrder.entrySet().stream()
            .<Object>map(e -> List.of(e.getKey().toString(), e.getValue()))
            .toList();
    Object[] args =
        Stream.concat(
                Stream.of(roomArgs(state, summary)),
                Stream.of(
                    json(members.stream().map(UUID::toString).toList()),
                    json(kicked.stream().map(UUID::toString).toList()),
                    json(joinEntries),
                    orEmpty(joinCodeHash),
                    state.provider().name()))
            .toArray();
    return "RESTORED".equals(redis.execute(RESTORE, keys, args));
  }

  /**
   * 입장 판정.
   *
   * @param allowNew 새 참여 허용 — 공개방·코드 대조 성공은 true, 비번방의 코드 없는 입장은 false(참여자만 통과)
   */
  public JoinOutcome join(String roomId, UUID userId, long nowMs, boolean allowNew) {
    String result =
        redis.execute(
            JOIN,
            List.of(
                RoomRedisKeys.info(roomId),
                RoomRedisKeys.members(roomId),
                RoomRedisKeys.kicked(roomId),
                RoomRedisKeys.joinOrder(roomId)),
            userId.toString(),
            Long.toString(nowMs),
            allowNew ? "1" : "0");
    return JoinOutcome.valueOf(result);
  }

  /**
   * 입장 판정에 드는 방 상태와 강퇴 여부를 한 번의 파이프라인으로 읽는다.
   *
   * @return 방 상태가 Redis에 없으면 빈 값
   */
  public Optional<JoinGate> joinGate(String roomId, UUID userId) {
    List<Object> results =
        redis.executePipelined(
            (RedisCallback<Object>)
                connection -> {
                  connection
                      .hashCommands()
                      .hMGet(
                          bytes(RoomRedisKeys.info(roomId)),
                          bytes("status"),
                          bytes("visibility"),
                          bytes("joinCodeHash"));
                  connection
                      .setCommands()
                      .sIsMember(bytes(RoomRedisKeys.kicked(roomId)), bytes(userId.toString()));
                  return null;
                });
    List<?> fields = (List<?>) results.get(0);
    if (fields.get(0) == null) {
      return Optional.empty();
    }
    return Optional.of(
        new JoinGate(
            RoomStatus.valueOf(fields.get(0).toString()),
            RoomVisibility.valueOf(fields.get(1).toString()),
            fields.get(2) == null ? null : fields.get(2).toString(),
            Boolean.TRUE.equals(results.get(1))));
  }

  /**
   * 비번방 입장 코드 시도를 하나 예약한다(대조 전에 틀린 횟수를 올린다). IP를 주면 사용자 키와 IP 키를 한 스크립트로 함께 센다 — 둘 중 하나라도 한도에 닿아
   * 있으면 어느 쪽도 올리지 않는다.
   *
   * @param clientIp 비회원의 접속 IP. null이면 사용자 키만 센다
   * @param limit 창 안에 틀릴 수 있는 횟수 — 두 키에 같은 한도다
   * @param window 창 길이 — 키마다 첫 예약 때 키 수명으로 건다
   * @return 0이면 예약함, 아니면 한도에 닿은 키 중 가장 긴 남은 창(ms, 최소 1)
   */
  public long reserveJoinAttempt(UUID userId, String clientIp, int limit, Duration window) {
    Long remaining =
        redis.execute(
            ATTEMPT_RESERVE,
            attemptKeys(userId, clientIp),
            Integer.toString(limit),
            Long.toString(window.toMillis()));
    return remaining == null ? 0 : remaining;
  }

  /**
   * 코드가 맞았을 때 예약한 시도를 되돌린다 — 예약 때와 같은 키들이다. 창이 끝나 키가 없으면 그 키는 건드리지 않는다.
   *
   * @param clientIp 예약 때 준 IP. null이면 사용자 키만
   * @return 하나라도 되돌렸으면 true
   */
  public boolean releaseJoinAttempt(UUID userId, String clientIp) {
    Long released = redis.execute(ATTEMPT_RELEASE, attemptKeys(userId, clientIp));
    return released != null && released > 0;
  }

  private static List<String> attemptKeys(UUID userId, String clientIp) {
    return clientIp == null
        ? List.of(RoomRedisKeys.joinAttempts(userId))
        : List.of(RoomRedisKeys.joinAttempts(userId), RoomRedisKeys.joinAttemptsByIp(clientIp));
  }

  /**
   * 접속 IP별 시도 횟수 키를 모두 지운다 — 대체 구현의 초기화가 쓴다. 로컬 대체 구현은 접속 IP가 하나라, 지우지 않으면 비회원이 한도만큼 틀린 뒤 창이 끝날 때까지
   * 모든 비회원의 입장 코드가 막힌다.
   */
  public void clearIpJoinAttempts() {
    List<String> keys = new ArrayList<>();
    try (Cursor<String> cursor =
        redis.scan(
            ScanOptions.scanOptions()
                .match(RoomRedisKeys.joinAttemptsByIp("*"))
                .count(100)
                .build())) {
      cursor.forEachRemaining(keys::add);
    }
    if (!keys.isEmpty()) {
      redis.delete(keys);
    }
  }

  /** 사용자들의 시도 횟수 키를 지운다 — 대체 구현의 초기화가 쓴다. */
  public void clearJoinAttempts(Collection<UUID> userIds) {
    redis.delete(userIds.stream().map(RoomRedisKeys::joinAttempts).toList());
  }

  /**
   * 강퇴 판정 — 요청자가 지금 방장이고 대상이 참여자면 참여자·입장 순서에서 빼고 강퇴 set에 넣는다.
   *
   * @param requesterId 강퇴를 요청한 사용자
   * @param targetId 강퇴할 사용자
   */
  public KickOutcome kick(String roomId, UUID requesterId, UUID targetId) {
    String result =
        redis.execute(
            KICK,
            List.of(
                RoomRedisKeys.info(roomId),
                RoomRedisKeys.members(roomId),
                RoomRedisKeys.kicked(roomId),
                RoomRedisKeys.joinOrder(roomId)),
            requesterId.toString(),
            targetId.toString());
    return KickOutcome.valueOf(result);
  }

  /**
   * 방 키를 지우고 로비에서 방을 뺀다. 다시 불러도 결과가 같다.
   *
   * @return 방 키가 있었으면 true
   */
  public boolean end(String roomId, long cowatchTitleId, RoomVisibility visibility) {
    List<String> keys = new ArrayList<>();
    keys.add(RoomRedisKeys.info(roomId));
    keys.add(RoomRedisKeys.members(roomId));
    keys.add(RoomRedisKeys.kicked(roomId));
    keys.add(RoomRedisKeys.joinOrder(roomId));
    keys.add(RoomRedisKeys.SUMMARY);
    keys.add(RoomRedisKeys.ANIME_COUNT);
    keys.add(RoomRedisKeys.ANIME_TITLE);
    keys.addAll(filterKeys(cowatchTitleId, visibility));
    return "DELETED".equals(redis.execute(END, keys, roomId, Long.toString(cowatchTitleId)));
  }

  /**
   * 네 시청자 점수 집합의 기존 멤버를 고친다.
   *
   * @return 방 상태가 있어 고쳤으면 true
   */
  public boolean updateViewers(
      String roomId, long cowatchTitleId, RoomVisibility visibility, long viewerCount) {
    List<String> keys = new ArrayList<>();
    keys.add(RoomRedisKeys.info(roomId));
    RoomRedisKeys.scopes(cowatchTitleId, visibility).stream()
        .map(RoomRedisKeys::viewers)
        .forEach(keys::add);
    return "UPDATED".equals(redis.execute(VIEWERS, keys, roomId, Long.toString(viewerCount)));
  }

  /** Redis 방장을 (방장, 버전)에 맞춘다. */
  public HostScriptResult changeHost(String roomId, UUID hostId, long hostVersion) {
    List<?> result =
        redis.execute(
            CHANGE_HOST,
            List.of(
                RoomRedisKeys.info(roomId),
                RoomRedisKeys.members(roomId),
                RoomRedisKeys.kicked(roomId)),
            hostId.toString(),
            Long.toString(hostVersion));
    HostScriptResult.Outcome outcome = HostScriptResult.Outcome.valueOf(result.get(0).toString());
    if (result.size() < 3) {
      return new HostScriptResult(outcome, null, 0);
    }
    return new HostScriptResult(
        outcome,
        UUID.fromString(result.get(1).toString()),
        Long.parseLong(result.get(2).toString()));
  }

  /** 방 상태와 사용자들을 한 번에 대조한다. 쓰지 않는다. */
  public RoomAuditResult audit(String roomId, Set<UUID> userIds) {
    List<?> result =
        redis.execute(
            AUDIT,
            List.of(
                RoomRedisKeys.info(roomId),
                RoomRedisKeys.members(roomId),
                RoomRedisKeys.kicked(roomId)),
            userIds.stream().map(UUID::toString).toArray());
    return new RoomAuditResult(
        RoomAuditStatus.valueOf(result.get(0).toString()),
        uuids((List<?>) result.get(1)),
        uuids((List<?>) result.get(2)));
  }

  /**
   * 사용자별 생성 잠금을 소유 토큰으로 건다.
   *
   * @return 잡았으면 true
   */
  public boolean tryCreateLock(UUID userId, String token, Duration ttl) {
    return Boolean.TRUE.equals(
        redis.opsForValue().setIfAbsent(RoomRedisKeys.createLock(userId), token, ttl));
  }

  /** 토큰이 같을 때만 생성 잠금을 푼다. */
  public void releaseCreateLock(UUID userId, String token) {
    redis.execute(LOCK_RELEASE, List.of(RoomRedisKeys.createLock(userId)), token);
  }

  /**
   * 열린 방의 상태. Redis에 없으면 빈 값.
   *
   * <p>필드 이름으로만 읽는다(통째로 읽지 않는다) — 방 상태의 입장 코드 해시가 스냅샷 쪽으로 따라 나오지 않게.
   */
  public Optional<RoomState> findState(String roomId) {
    List<Object> values =
        redis
            .opsForHash()
            .multiGet(RoomRedisKeys.info(roomId), List.<Object>copyOf(RoomState.FIELDS));
    if (values.stream().allMatch(Objects::isNull)) {
      return Optional.empty();
    }
    Map<Object, Object> hash = new LinkedHashMap<>();
    for (int i = 0; i < RoomState.FIELDS.size(); i++) {
      hash.put(RoomState.FIELDS.get(i), values.get(i));
    }
    return Optional.of(RoomState.fromHash(roomId, hash));
  }

  public boolean isMember(String roomId, UUID userId) {
    return Boolean.TRUE.equals(
        redis.opsForSet().isMember(RoomRedisKeys.members(roomId), userId.toString()));
  }

  public boolean isKicked(String roomId, UUID userId) {
    return Boolean.TRUE.equals(
        redis.opsForSet().isMember(RoomRedisKeys.kicked(roomId), userId.toString()));
  }

  /**
   * 사용자가 참여자인 열린 방과 그 첫 입장 시각 — 전체 시청자 점수 집합에 있는 방만 본다(되살아나기 전의 방은 빠진다).
   *
   * <p>방마다 두 번씩 부르지 않게 파이프라인 한 번으로 묻는다. 열린 방이 수천 개가 되면 사용자별 색인을 더한다.
   *
   * @return 방 → 첫 입장 epoch ms, 넣은 순서 그대로
   */
  public Map<String, Long> participations(UUID userId) {
    Set<String> roomIds = redis.opsForZSet().range(RoomRedisKeys.viewers(RoomRedisKeys.ALL), 0, -1);
    if (roomIds == null || roomIds.isEmpty()) {
      return Map.of();
    }
    List<String> ordered = List.copyOf(roomIds);
    byte[] user = bytes(userId.toString());
    List<Object> answers =
        redis.executePipelined(
            (RedisCallback<Object>)
                connection -> {
                  for (String roomId : ordered) {
                    connection.setCommands().sIsMember(bytes(RoomRedisKeys.members(roomId)), user);
                    connection.zSetCommands().zScore(bytes(RoomRedisKeys.joinOrder(roomId)), user);
                  }
                  return null;
                });
    Map<String, Long> joined = new LinkedHashMap<>();
    for (int i = 0; i < ordered.size(); i++) {
      boolean member = Boolean.TRUE.equals(answers.get(2 * i));
      Object score = answers.get(2 * i + 1);
      if (member && score instanceof Double joinedAt) {
        joined.put(ordered.get(i), joinedAt.longValue());
      }
    }
    return joined;
  }

  /**
   * 로비 한 페이지 — 커서 점수 다음(배타) 멤버를 방향대로 꺼내 요약·시청자 수를 붙이고, 집합 크기를 같은 시점에 센다.
   *
   * @param afterScore 커서 점수. 첫 페이지면 null
   * @param limit 꺼낼 멤버 수(고아 포함)
   */
  public LobbyPageRead lobbyPage(LobbySelection selection, Long afterScore, int limit) {
    List<?> result =
        redis.execute(
            LOBBY_PAGE,
            lobbyKeys(selection),
            afterScore == null ? "" : Long.toString(afterScore),
            direction(selection),
            Integer.toString(limit));
    List<LobbyEntry> entries = new ArrayList<>();
    for (int i = 0; i < result.size() - 1; i++) {
      entries.add(lobbyEntry((List<?>) result.get(i)));
    }
    return new LobbyPageRead(entries, ((Number) result.get(result.size() - 1)).longValue());
  }

  /** 로비 검색용 — 고른 집합 전체를 방향대로. 열린 방은 수백 개라 한 번에 읽는다. */
  public List<LobbyEntry> lobbyScan(LobbySelection selection) {
    List<?> result = redis.execute(LOBBY_SCAN, lobbyKeys(selection), direction(selection));
    return result.stream().map(entry -> lobbyEntry((List<?>) entry)).toList();
  }

  /** 작품 집계 두 hash를 한 번에 읽는다 — 열린 방 전체 기준이다. 작품 값은 {@link LobbyAnime} JSON이다. */
  public List<AnimeRoomCount> animeRoomCounts() {
    List<Object> hashes =
        redis.executePipelined(
            (RedisCallback<Object>)
                connection -> {
                  connection.hashCommands().hGetAll(bytes(RoomRedisKeys.ANIME_COUNT));
                  connection.hashCommands().hGetAll(bytes(RoomRedisKeys.ANIME_TITLE));
                  return null;
                });
    Map<?, ?> counts = (Map<?, ?>) hashes.get(0);
    Map<?, ?> titles = (Map<?, ?>) hashes.get(1);
    List<AnimeRoomCount> result = new ArrayList<>();
    counts.forEach(
        (id, count) -> {
          Object value = titles.get(id);
          LobbyAnime anime =
              value == null ? null : jsonMapper.readValue(value.toString(), LobbyAnime.class);
          result.add(
              new AnimeRoomCount(
                  Long.parseLong(id.toString()),
                  anime == null ? null : anime.animeId(),
                  anime == null ? null : anime.title(),
                  Long.parseLong(count.toString())));
        });
    return result;
  }

  /** 로비 요약의 방장을 방 상태 hash의 지금 방장으로 맞춘다 — 스크립트 안에서 읽은 값으로 쓴다. */
  public SummaryPatch patchSummaryHost(String roomId) {
    return SummaryPatch.valueOf(
        redis.execute(
            SUMMARY_PATCH,
            List.of(RoomRedisKeys.info(roomId), RoomRedisKeys.SUMMARY),
            roomId,
            "host",
            ""));
  }

  /**
   * 로비 요약의 지금 회차를 바꾼다.
   *
   * @param nowEpisode 동기화 상태에서 막 읽은 회차
   */
  public SummaryPatch patchSummaryEpisode(String roomId, EpisodeRef nowEpisode) {
    return SummaryPatch.valueOf(
        redis.execute(
            SUMMARY_PATCH,
            List.of(RoomRedisKeys.info(roomId), RoomRedisKeys.SUMMARY),
            roomId,
            "episode",
            json(nowEpisode)));
  }

  /**
   * 로비 요약의 편성 시작 시각을 null로 쓴다 — 편성이 다른 방으로 옮겨 간 옛 방. 요약이 없으면 쓰지 않는다.
   *
   * @return {@code PATCHED} · {@code SAME}(이미 null) · {@code ABSENT}(요약 없음)
   */
  public SummaryPatch clearSummarySchedule(String roomId) {
    return SummaryPatch.valueOf(
        redis.execute(SUMMARY_UNSCHEDULE, List.of(RoomRedisKeys.SUMMARY), roomId));
  }

  /** 로비 요약이 있는 방 전부. */
  public Set<String> summaryRoomIds() {
    return redis.opsForHash().keys(RoomRedisKeys.SUMMARY).stream()
        .map(Object::toString)
        .collect(Collectors.toSet());
  }

  /** 방 하나의 로비 요약. 없으면 빈 값. */
  public Optional<RoomSummary> findSummary(String roomId) {
    Object value = redis.opsForHash().get(RoomRedisKeys.SUMMARY, roomId);
    return value == null
        ? Optional.empty()
        : Optional.of(jsonMapper.readValue(value.toString(), RoomSummary.class));
  }

  /**
   * 요약만 빠진 방에 요약·필터 집합·작품 집계를 되살린다 — 방 상태가 있고 요약이 없을 때만.
   *
   * @param state 방 상태(작품·방 종류로 필터 집합을 고른다)
   * @param summary 새로 만든 요약
   */
  public SummaryRestore restoreSummary(RoomState state, RoomSummary summary) {
    String roomId = state.roomId();
    List<String> scopes = RoomRedisKeys.scopes(state.cowatchTitleId(), state.visibility());
    List<String> keys = new ArrayList<>();
    keys.add(RoomRedisKeys.info(roomId));
    keys.add(RoomRedisKeys.SUMMARY);
    keys.add(RoomRedisKeys.ANIME_COUNT);
    keys.add(RoomRedisKeys.ANIME_TITLE);
    scopes.stream().map(RoomRedisKeys::viewers).forEach(keys::add);
    scopes.stream().map(RoomRedisKeys::created).forEach(keys::add);
    return SummaryRestore.valueOf(
        redis.execute(
            SUMMARY_RESTORE,
            keys,
            roomId,
            json(summary),
            Long.toString(state.cowatchTitleId()),
            json(LobbyAnime.of(summary.anime()))));
  }

  /**
   * 모든 필터 집합에서 요약이 없는 멤버를 뺀다.
   *
   * @return 뺀 멤버 — 여러 집합에서 빠진 방은 여러 번 나온다
   */
  public List<String> sweepOrphans() {
    List<String> setKeys = new ArrayList<>();
    for (String pattern : List.of(RoomRedisKeys.viewers("*"), RoomRedisKeys.created("*"))) {
      try (Cursor<String> keys =
          redis.scan(ScanOptions.scanOptions().match(pattern).count(100).build())) {
        keys.forEachRemaining(setKeys::add);
      }
    }
    List<String> removed = new ArrayList<>();
    for (String setKey : setKeys) {
      List<?> swept = redis.execute(ORPHAN_SWEEP, List.of(setKey, RoomRedisKeys.SUMMARY));
      swept.forEach(member -> removed.add(member.toString()));
    }
    return removed;
  }

  /**
   * 요약 방장을 방마다 방 상태 hash의 지금 방장으로 맞춘다 — 방마다 스크립트를 파이프라인 한 번으로 보낸다.
   *
   * @param roomIds 요약이 있는 방
   */
  public void resyncSummaryHosts(Collection<String> roomIds) {
    if (roomIds.isEmpty()) {
      return;
    }
    byte[] source = bytes(SUMMARY_PATCH.getScriptAsString());
    redis.executePipelined(
        (RedisCallback<Object>)
            connection -> {
              for (String roomId : roomIds) {
                connection
                    .scriptingCommands()
                    .eval(
                        source,
                        ReturnType.VALUE,
                        2,
                        bytes(RoomRedisKeys.info(roomId)),
                        bytes(RoomRedisKeys.SUMMARY),
                        bytes(roomId),
                        bytes("host"),
                        bytes(""));
              }
              return null;
            });
  }

  /**
   * 대조 잠금을 소유 토큰으로 건다.
   *
   * @return 잡았으면 true
   */
  public boolean tryReconcileLock(String token, Duration ttl) {
    return Boolean.TRUE.equals(
        redis.opsForValue().setIfAbsent(RoomRedisKeys.RECONCILE_LOCK, token, ttl));
  }

  /** 토큰이 같을 때만 대조 잠금을 푼다. */
  public void releaseReconcileLock(String token) {
    redis.execute(LOCK_RELEASE, List.of(RoomRedisKeys.RECONCILE_LOCK), token);
  }

  private static List<String> lobbyKeys(LobbySelection selection) {
    return List.of(
        selection.key(), RoomRedisKeys.SUMMARY, RoomRedisKeys.viewers(RoomRedisKeys.ALL));
  }

  private static String direction(LobbySelection selection) {
    return selection.descending() ? "desc" : "asc";
  }

  /** 스크립트가 돌려준 점수는 정수 문자열이다 — double을 거치지 않고 long으로 읽는다. */
  private LobbyEntry lobbyEntry(List<?> entry) {
    Object summary = entry.get(2);
    Object viewers = entry.get(3);
    return new LobbyEntry(
        entry.get(0).toString(),
        integer(entry.get(1)),
        summary == null ? null : jsonMapper.readValue(summary.toString(), RoomSummary.class),
        viewers == null ? 0 : integer(viewers) / (long) VIEWER_SCORE_UNIT);
  }

  private static long integer(Object score) {
    return new BigDecimal(score.toString()).longValueExact();
  }

  private List<String> roomKeys(RoomState state) {
    String roomId = state.roomId();
    List<String> keys = new ArrayList<>();
    keys.add(RoomRedisKeys.info(roomId));
    keys.add(RoomRedisKeys.members(roomId));
    keys.add(RoomRedisKeys.joinOrder(roomId));
    keys.add(RoomRedisKeys.SUMMARY);
    keys.add(RoomRedisKeys.SEQ);
    keys.add(RoomRedisKeys.ANIME_COUNT);
    keys.add(RoomRedisKeys.ANIME_TITLE);
    keys.addAll(filterKeys(state.cowatchTitleId(), state.visibility()));
    return keys;
  }

  private static List<String> filterKeys(long cowatchTitleId, RoomVisibility visibility) {
    List<String> scopes = RoomRedisKeys.scopes(cowatchTitleId, visibility);
    List<String> keys = new ArrayList<>();
    scopes.stream().map(RoomRedisKeys::viewers).forEach(keys::add);
    scopes.stream().map(RoomRedisKeys::created).forEach(keys::add);
    return keys;
  }

  private Object[] roomArgs(RoomState state, RoomSummary summary) {
    return new Object[] {
      state.roomId(),
      state.visibility().name(),
      state.title(),
      Long.toString(state.cowatchTitleId()),
      Long.toString(state.startCowatchEpisodeId()),
      Long.toString(state.endCowatchEpisodeId()),
      state.hostId().toString(),
      Long.toString(state.hostVersion()),
      Long.toString(state.createdAtMs()),
      json(summary),
      json(LobbyAnime.of(summary.anime()))
    };
  }

  private static String orEmpty(String value) {
    return value == null ? "" : value;
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private String json(Object value) {
    return jsonMapper.writeValueAsString(value);
  }

  private static Set<UUID> uuids(List<?> values) {
    return values.stream().map(v -> UUID.fromString(v.toString())).collect(Collectors.toSet());
  }

  private static <T> RedisScript<T> script(String name, Class<T> resultType) {
    DefaultRedisScript<T> script = new DefaultRedisScript<>();
    script.setLocation(new ClassPathResource("redis/" + name + ".lua"));
    script.setResultType(resultType);
    return script;
  }
}
