package com.yris.cowatch.common.profile;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 비회원 명부 — 비회원이 인증할 때 토큰이 실어 온 이름을 14일 보관한다.
 *
 * <p>비회원은 core에 프로필이 없다. core 프로필 조회를 비회원 번호로 부르면 「없음」이 1시간 캐시되므로, 이름 해소({@link
 * CoreDisplayNameResolver})는 이 명부를 먼저 보고 여기 없는 번호만 core에 묻는다.
 *
 * <p>입장(REST)과 실시간 연결 때마다 다시 써서 보관 기한을 처음부터 센다. 14일 넘게 오지 않은 비회원은 명부에서 빠지고, 그 뒤로는 회원과 구별되지 않는다.
 *
 * <p>Redis 오류를 삼키지 않는다 — 쓰는 쪽마다 실패의 뜻이 달라서(이름 해소는 빼고 넘어가고, 방장 위임은 다시 시도한다) 부르는 쪽이 정한다.
 */
@Component
public class GuestDirectory {

  static final String KEY_PREFIX = "cowatch:guest:";
  static final Duration KEEP_FOR = Duration.ofDays(14);

  private final StringRedisTemplate redis;
  private final JsonMapper jsonMapper;

  public GuestDirectory(StringRedisTemplate redis, JsonMapper jsonMapper) {
    this.redis = redis;
    this.jsonMapper = jsonMapper;
  }

  /** 비회원 이름을 남기고 보관 기한을 14일로 다시 건다. */
  public void remember(DisplayName guest) {
    redis.opsForValue().set(key(guest.userId()), json(jsonMapper, guest), KEEP_FOR);
  }

  /** 저장 값 — 이름과 식별 코드 두 칸이다. 방 이름 보관({@link GuestRoomNames})도 같은 꼴을 쓴다. */
  static String json(JsonMapper jsonMapper, DisplayName name) {
    Map<String, Object> entry = new LinkedHashMap<>();
    entry.put("nickname", name.nickname());
    entry.put("nicknameCode", name.nicknameCode());
    return jsonMapper.writeValueAsString(entry);
  }

  /**
   * 명부에 있는 사용자의 이름.
   *
   * @return 명부에 있는 비회원만 담긴다 — 회원과 보관 기한이 지난 비회원, 읽지 못한 값은 빠진다
   */
  public Map<UUID, DisplayName> names(Collection<UUID> userIds) {
    if (userIds.isEmpty()) {
      return Map.of();
    }
    List<UUID> ordered = List.copyOf(userIds);
    List<String> values = redis.opsForValue().multiGet(ordered.stream().map(this::key).toList());
    Map<UUID, DisplayName> names = new HashMap<>();
    if (values == null) {
      return names;
    }
    for (int i = 0; i < ordered.size(); i++) {
      DisplayName name = parse(jsonMapper, ordered.get(i), values.get(i));
      if (name != null) {
        names.put(ordered.get(i), name);
      }
    }
    return names;
  }

  /** 이름이 둘 다 문자열인 값만 읽는다 — 형식이 틀린 값은 명부에 없는 것으로 본다. */
  static DisplayName parse(JsonMapper jsonMapper, UUID userId, String value) {
    if (value == null) {
      return null;
    }
    JsonNode node;
    try {
      node = jsonMapper.readTree(value);
    } catch (RuntimeException e) {
      return null;
    }
    if (node == null
        || !node.isObject()
        || node.get("nickname") == null
        || !node.get("nickname").isString()
        || node.get("nicknameCode") == null
        || !node.get("nicknameCode").isString()) {
      return null;
    }
    return new DisplayName(
        userId, node.get("nickname").asString(), node.get("nicknameCode").asString());
  }

  private String key(UUID userId) {
    return KEY_PREFIX + userId;
  }
}
