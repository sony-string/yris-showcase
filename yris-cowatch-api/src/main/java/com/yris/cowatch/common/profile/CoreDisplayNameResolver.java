package com.yris.cowatch.common.profile;

import com.yris.cowatch.common.profile.CoreProfileClient.CoreProfileUnavailableException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * core 내부 API로 닉네임을 푼다 — Redis 캐시(조회 뒤 10분 신선·1시간 보관) 뒤에 둔다.
 *
 * <p>10분 안의 값은 그대로 쓰고, 없거나 10분이 지난 것만 core에 100명씩 나눠 묻는다. core 응답에 없는 사용자(탈퇴·없음)도 「없음」으로 캐시한다 — 그러지
 * 않으면 없는 사용자를 볼 때마다 core를 부른다.
 *
 * <p>core 호출(재시도를 합친 한 번)이 실패하거나 제한 시간을 넘기거나 200이 아닌 응답이면 그 조각의 사용자마다 1시간 안의 이전 값을 쓰고, 이전 값도 없으면
 * 결과에서 뺀다(호출자가 닉네임을 null로 낸다). 이 인스턴스에서 연속 3번 실패하면 30초 동안 core를 부르지 않는다 — 장애 중인 core를 계속 두드려 요청마다
 * 300ms씩 묶이지 않게. 한두 번의 실패로는 막지 않는다: core 재기동 직후 첫 조회는 느리기 쉽고 재배포 중 재시도는 DNS 캐시의 옛 주소로 다시 가서, 한 번에
 * 막으면 배포마다 새 닉네임이 30초씩 빈다. 셈은 호출이 끝난 순서로 하고, 한 번이라도 성공하면 0으로, 차단에 들어갈 때도 0으로 되돌린다. 해소기를 쓰는 모든
 * 호출자(스냅샷·로비·동기화·채팅)가 이 차단을 함께 따른다.
 *
 * <p>해석할 수 없는 캐시 값(형식이 깨졌거나 다른 판의 값)은 없는 것으로 보고 core에서 다시 받아 덮어쓰며, 그 개수만 WARN으로 남긴다. 해소 과정의 어떤
 * 예외(캐시 읽기·해석·쓰기, core 호출)도 호출자에게 던지지 않는다 — 푼 사용자는 그대로 돌려주고 못 푼 사용자만 빠진다.
 *
 * <p>비회원은 core에 묻지 않는다. 먼저 비회원 명부({@link GuestDirectory})를 보고, 거기 있는 번호는 명부의 이름으로 풀고 나머지만 위 경로로 보낸다
 * — 비회원 번호로 core를 부르면 「없음」이 1시간 캐시된다. 명부를 읽지 못하면 모두 회원으로 보고 넘어간다. 방 안의 이름은 그 방 이름을 명부보다 먼저 본다
 * ({@link #resolve(String, Set)}).
 *
 * <p>{@code stub} 프로파일에서는 고정 닉네임 해소기가 대신한다.
 */
@Slf4j
@Component
@Profile("!stub")
@EnableConfigurationProperties(CoreProperties.class)
public class CoreDisplayNameResolver implements DisplayNameResolver {

  static final String KEY_PREFIX = "cowatch:profile:";
  static final Duration FRESH_FOR = Duration.ofMinutes(10);
  static final Duration KEEP_FOR = Duration.ofHours(1);
  static final Duration BREAKER_OPEN_FOR = Duration.ofSeconds(30);
  static final int FAILURES_TO_OPEN = 3;
  static final int BATCH = 100;

  private final StringRedisTemplate redis;
  private final CoreProfileClient client;
  private final JsonMapper jsonMapper;
  private final Clock clock;

  /** 같은 Redis·같은 JSON 규칙의 명부 — 해소기가 이미 들고 있는 둘로 만든다. */
  private final GuestDirectory guests;

  /** 비회원의 방 이름 — 명부와 같이 해소기가 들고 있는 둘로 만든다. */
  private final GuestRoomNames roomNames;

  /** 차단이 풀리는 시각(epoch ms). 인스턴스 메모리라 서버마다 따로 건다. */
  private final AtomicLong breakerOpenUntil = new AtomicLong();

  /** 이어진 core 호출 실패 수 — 끝난 순서로 센다. 성공 한 번이나 차단 시작에 0. */
  private final AtomicInteger consecutiveFailures = new AtomicInteger();

  @Autowired
  public CoreDisplayNameResolver(
      StringRedisTemplate redis, JsonMapper jsonMapper, Clock clock, CoreProperties core) {
    this(redis, new CoreProfileClient(core.internalBaseUrl(), jsonMapper), jsonMapper, clock);
  }

  CoreDisplayNameResolver(
      StringRedisTemplate redis, CoreProfileClient client, JsonMapper jsonMapper, Clock clock) {
    this.redis = redis;
    this.client = client;
    this.jsonMapper = jsonMapper;
    this.clock = clock;
    this.guests = new GuestDirectory(redis, jsonMapper);
    this.roomNames = new GuestRoomNames(redis, jsonMapper);
  }

  /**
   * 그 방 이름이 있는 비회원은 그 이름으로 풀고, 나머지는 {@link #resolve(Set)}로 보낸다.
   *
   * <p>방 이름을 읽지 못하면 비회원(명부에 있는 번호)은 이름 없이 둔다 — 명부의 이름은 방 사이에 공통인 토큰의 이름이라, 내보내면 다른 방에서 같은 사람임이
   * 드러난다. 회원만 평소대로 푼다.
   */
  @Override
  public Map<UUID, DisplayName> resolve(String roomId, Set<UUID> userIds) {
    if (userIds.isEmpty()) {
      return Map.of();
    }
    Map<UUID, DisplayName> inRoom;
    try {
      inRoom = roomNames.names(roomId, userIds);
    } catch (RuntimeException e) {
      log.warn(
          "guest room names unreadable — leaving guests unnamed cause={}", e.getClass().getName());
      Map<UUID, DisplayName> resolved = resolve(userIds);
      resolved.keySet().removeAll(guestNames(userIds).keySet());
      return resolved;
    }
    Map<UUID, DisplayName> resolved = new HashMap<>(inRoom);
    Set<UUID> others = new HashSet<>(userIds);
    others.removeAll(resolved.keySet());
    resolved.putAll(resolve(others));
    return resolved;
  }

  @Override
  public Map<UUID, DisplayName> resolve(Set<UUID> userIds) {
    if (userIds.isEmpty()) {
      return Map.of();
    }
    Map<UUID, DisplayName> resolved = new HashMap<>(guestNames(userIds));
    List<UUID> members = userIds.stream().filter(userId -> !resolved.containsKey(userId)).toList();
    if (members.isEmpty()) {
      return resolved;
    }
    try {
      resolveInto(members, resolved);
    } catch (RuntimeException e) {
      // 단계마다 잡으므로 여기 오는 것은 예상 밖의 오류다. 푼 만큼만 돌려준다 — 메시지에 사용자 값이 실릴 수 있어 종류만 남긴다.
      log.warn(
          "display name resolution stopped — returning resolved so far resolved={} cause={}",
          resolved.size(),
          e.getClass().getName());
    }
    return resolved;
  }

  /** 명부에 있는 번호(비회원)를 빼고 나머지만 core 경로로 푼다. */
  @Override
  public Map<UUID, DisplayName> resolveMembers(Set<UUID> userIds) {
    if (userIds.isEmpty()) {
      return Map.of();
    }
    Set<UUID> guestIds = guestNames(userIds).keySet();
    List<UUID> members = userIds.stream().filter(userId -> !guestIds.contains(userId)).toList();
    Map<UUID, DisplayName> resolved = new HashMap<>();
    if (members.isEmpty()) {
      return resolved;
    }
    try {
      resolveInto(members, resolved);
    } catch (RuntimeException e) {
      log.warn(
          "display name resolution stopped — returning resolved so far resolved={} cause={}",
          resolved.size(),
          e.getClass().getName());
    }
    return resolved;
  }

  /** 명부의 비회원 이름. 읽지 못하면 비회원이 없는 것으로 본다 — 그 번호는 core로 가서 「없음」이 된다. */
  private Map<UUID, DisplayName> guestNames(Set<UUID> userIds) {
    try {
      return guests.names(userIds);
    } catch (RuntimeException e) {
      log.warn(
          "guest directory unreadable — treating all as members cause={}", e.getClass().getName());
      return Map.of();
    }
  }

  private void resolveInto(List<UUID> ordered, Map<UUID, DisplayName> resolved) {
    long now = clock.millis();
    Map<UUID, Cached> cached = readCache(ordered);

    List<UUID> stale = new ArrayList<>();
    for (UUID userId : ordered) {
      Cached entry = cached.get(userId);
      if (entry != null && now - entry.fetchedAt() < FRESH_FOR.toMillis()) {
        entry.name().ifPresent(name -> resolved.put(userId, name));
      } else {
        stale.add(userId);
      }
    }

    for (int from = 0; from < stale.size(); from += BATCH) {
      List<UUID> chunk = stale.subList(from, Math.min(from + BATCH, stale.size()));
      if (breakerOpen()) {
        fallBack(chunk, cached, resolved);
        continue;
      }
      Map<UUID, DisplayName> fetched;
      try {
        fetched = client.fetch(chunk);
      } catch (RuntimeException e) {
        recordFailure(chunk.size(), e);
        fallBack(chunk, cached, resolved);
        continue;
      }
      consecutiveFailures.set(0);
      resolved.putAll(fetched);
      writeCache(chunk, fetched);
    }
  }

  private boolean breakerOpen() {
    return clock.millis() < breakerOpenUntil.get();
  }

  /** 실패를 하나 센다. 셋째 연속 실패면 셈을 0으로 되돌리며 차단을 건다 — 셈과 차단 판정을 한 번의 원자 갱신으로 해 동시 실패가 겹쳐도 꼬이지 않는다. */
  private void recordFailure(int users, RuntimeException e) {
    boolean opened =
        consecutiveFailures.updateAndGet(n -> n + 1 >= FAILURES_TO_OPEN ? 0 : n + 1) == 0;
    if (opened) {
      breakerOpenUntil.set(clock.millis() + BREAKER_OPEN_FOR.toMillis());
    }
    log.warn(
        "core profile lookup failed — using previous values users={} timedOut={} breakerOpened={}"
            + " cause={}",
        users,
        e instanceof CoreProfileUnavailableException unavailable && unavailable.timedOut(),
        opened,
        e instanceof CoreProfileUnavailableException && e.getCause() != null
            ? e.getCause().toString()
            : e.getClass().getName());
  }

  /** 1시간 보관 중인 이전 값 — 키가 살아 있으면 1시간 안이다. 「없음」이던 사용자는 그대로 뺀다. */
  private static void fallBack(
      List<UUID> chunk, Map<UUID, Cached> cached, Map<UUID, DisplayName> resolved) {
    for (UUID userId : chunk) {
      Cached entry = cached.get(userId);
      if (entry != null) {
        entry.name().ifPresent(name -> resolved.put(userId, name));
      }
    }
  }

  /** 캐시 값 — 읽지 못하면 모두 없는 것으로, 해석하지 못한 값은 그 사용자만 없는 것으로 본다. */
  private Map<UUID, Cached> readCache(List<UUID> userIds) {
    Map<UUID, Cached> cached = new HashMap<>();
    List<String> values;
    try {
      values = redis.opsForValue().multiGet(userIds.stream().map(this::key).toList());
    } catch (RuntimeException e) {
      log.warn("core profile cache unreadable — asking core cause={}", e.getClass().getName());
      return cached;
    }
    if (values == null) {
      return cached;
    }
    int unparsable = 0;
    for (int i = 0; i < userIds.size(); i++) {
      String value = values.get(i);
      if (value == null) {
        continue;
      }
      Optional<Cached> entry = Cached.parse(userIds.get(i), value, jsonMapper);
      if (entry.isPresent()) {
        cached.put(userIds.get(i), entry.get());
      } else {
        unparsable++;
      }
    }
    if (unparsable > 0) {
      log.warn("core profile cache values unparsable — treated as missing count={}", unparsable);
    }
    return cached;
  }

  /** 받은 값을 캐시에 쓴다. 쓰기가 실패해도 이미 푼 닉네임은 그대로 둔다 — 다음 해소가 core에 다시 묻는다. */
  private void writeCache(List<UUID> chunk, Map<UUID, DisplayName> fetched) {
    long now = clock.millis();
    try {
      for (UUID userId : chunk) {
        DisplayName name = fetched.get(userId);
        Map<String, Object> entry = new LinkedHashMap<>();
        if (name == null) {
          entry.put("displayName", null);
        } else {
          Map<String, Object> displayName = new LinkedHashMap<>();
          displayName.put("nickname", name.nickname());
          displayName.put("nicknameCode", name.nicknameCode());
          entry.put("displayName", displayName);
        }
        entry.put("fetchedAt", now);
        redis.opsForValue().set(key(userId), jsonMapper.writeValueAsString(entry), KEEP_FOR);
      }
    } catch (RuntimeException e) {
      log.warn(
          "core profile cache write failed users={} cause={}",
          chunk.size(),
          e.getClass().getName());
    }
  }

  private String key(UUID userId) {
    return KEY_PREFIX + userId;
  }

  /**
   * 캐시 값.
   *
   * @param displayName 닉네임 — 「없음」이면 null
   * @param fetchedAt core에서 받은 시각(epoch ms) — 10분 신선도를 이것으로 가른다
   */
  private record Cached(DisplayName displayName, long fetchedAt) {

    Optional<DisplayName> name() {
      return Optional.ofNullable(displayName);
    }

    /**
     * 이 해소기가 쓰는 모양({@code {displayName: null 또는 {nickname, nicknameCode}, fetchedAt: epoch ms
     * 정수}})일 때만 읽는다.
     *
     * @return JSON이 아니거나 칸이 빠졌거나 타입이 다르면(다른 판의 값) 빈 값
     */
    static Optional<Cached> parse(UUID userId, String value, JsonMapper jsonMapper) {
      JsonNode node;
      try {
        node = jsonMapper.readTree(value);
      } catch (RuntimeException e) {
        return Optional.empty();
      }
      if (node == null || !node.isObject() || !node.has("displayName")) {
        return Optional.empty();
      }
      JsonNode fetchedAt = node.get("fetchedAt");
      if (fetchedAt == null || !fetchedAt.isIntegralNumber() || !fetchedAt.canConvertToLong()) {
        return Optional.empty();
      }
      JsonNode name = node.get("displayName");
      if (name.isNull()) {
        return Optional.of(new Cached(null, fetchedAt.asLong()));
      }
      if (!name.isObject()
          || !textOrNull(name.get("nickname"))
          || !textOrNull(name.get("nicknameCode"))) {
        return Optional.empty();
      }
      return Optional.of(
          new Cached(
              new DisplayName(userId, text(name, "nickname"), text(name, "nicknameCode")),
              fetchedAt.asLong()));
    }

    private static boolean textOrNull(JsonNode value) {
      return value == null || value.isNull() || value.isString();
    }

    private static String text(JsonNode node, String field) {
      JsonNode value = node.get(field);
      return value == null || value.isNull() ? null : value.asString();
    }
  }
}
