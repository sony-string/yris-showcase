package com.yris.cowatch.common.profile;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비회원의 방 이름 보관 — 같은 비회원이라도 방마다 다른 이름을 쓴다. (방, 비회원)마다 이름 하나를 14일 보관하고, 그 방에 다시 들어올 때마다 보관 기한을 처음부터
 * 센다.
 *
 * <p>한 번 남긴 이름은 바꾸지 않는다 — 지난 메시지·입장 알림의 이름도 읽을 때 여기서 풀어, 그 방에서 비회원의 이름이 처음부터 끝까지 같다. 비회원 번호는 그대로라
 * 비회원 기록(비회원 표)은 늘지 않는다.
 *
 * <p>Redis 오류를 삼키지 않는다 — 부르는 쪽이 정한다(입장은 남기지 않고 넘어가고, 이름 해소는 비회원 명부의 이름으로 대신한다).
 */
@Component
public class GuestRoomNames {

  static final String KEY_PREFIX = "cowatch:guest-room-name:";
  static final Duration KEEP_FOR = Duration.ofDays(14);

  private final StringRedisTemplate redis;
  private final JsonMapper jsonMapper;

  public GuestRoomNames(StringRedisTemplate redis, JsonMapper jsonMapper) {
    this.redis = redis;
    this.jsonMapper = jsonMapper;
  }

  /**
   * 그 방에서 쓰는 이름을 읽고 보관 기한을 14일로 다시 건다.
   *
   * @return 남긴 이름. 없거나 형식이 틀렸으면 빈 값
   */
  public Optional<DisplayName> touch(String roomId, UUID guestId) {
    String value = redis.opsForValue().getAndExpire(key(roomId, guestId), KEEP_FOR);
    return Optional.ofNullable(GuestDirectory.parse(jsonMapper, guestId, value));
  }

  /**
   * 그 방에서 쓰는 이름의 보관 기한을 14일로 다시 건다 — 이름이 없으면 아무것도 하지 않는다.
   *
   * @return 이름이 있어 기한을 다시 걸었으면 true
   */
  public boolean refresh(String roomId, UUID guestId) {
    return Boolean.TRUE.equals(redis.expire(key(roomId, guestId), KEEP_FOR));
  }

  /**
   * 그 방의 이름이 없을 때만 남긴다 — 같은 비회원의 입장이 겹쳐도 이름은 하나다.
   *
   * @return 그 방의 이름 — 이미 있었으면 있던 이름
   */
  public DisplayName keep(String roomId, DisplayName name) {
    String key = key(roomId, name.userId());
    if (Boolean.TRUE.equals(
        redis.opsForValue().setIfAbsent(key, GuestDirectory.json(jsonMapper, name), KEEP_FOR))) {
      return name;
    }
    DisplayName kept =
        GuestDirectory.parse(jsonMapper, name.userId(), redis.opsForValue().get(key));
    return kept == null ? name : kept;
  }

  /**
   * 그 방에서 쓰는 이름들.
   *
   * @return 그 방 이름이 남아 있는 비회원만 담긴다 — 회원과 이름이 없는 비회원은 빠진다
   */
  public Map<UUID, DisplayName> names(String roomId, Collection<UUID> userIds) {
    if (userIds.isEmpty()) {
      return Map.of();
    }
    List<UUID> ordered = List.copyOf(userIds);
    List<String> values =
        redis.opsForValue().multiGet(ordered.stream().map(id -> key(roomId, id)).toList());
    Map<UUID, DisplayName> names = new HashMap<>();
    if (values == null) {
      return names;
    }
    for (int i = 0; i < ordered.size(); i++) {
      DisplayName name = GuestDirectory.parse(jsonMapper, ordered.get(i), values.get(i));
      if (name != null) {
        names.put(ordered.get(i), name);
      }
    }
    return names;
  }

  private static String key(String roomId, UUID guestId) {
    return KEY_PREFIX + roomId + ":" + guestId;
  }
}
