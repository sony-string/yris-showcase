package com.yris.cowatch.common.stub;

import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.profile.GuestDirectory;
import com.yris.cowatch.common.profile.GuestRoomNames;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 고정 닉네임 — 민우#001233 · 영표#000412 · 의현#007781 · 방문자#009000. 비회원은 그 방 이름(방 안의 이름)이나 비회원 명부의 이름이고, 그
 * 밖의 모르는 사용자는 결과에서 빠진다.
 *
 * <p>{@code stub} 프로파일에서 core 없이 닉네임을 채운다. 그 밖의 프로파일은 core 해소기다. 비회원 명부는 운영과 같은 것을 쓴다 — 로컬 core가
 * 발급한 비회원 토큰으로도 이름이 나온다.
 */
@Slf4j
@Component
@Profile("stub")
public class FixedDisplayNameResolver implements DisplayNameResolver {

  private static final Map<UUID, DisplayName> NAMES =
      Map.of(
          StubFixtures.U1, new DisplayName(StubFixtures.U1, "민우", "001233"),
          StubFixtures.U2, new DisplayName(StubFixtures.U2, "영표", "000412"),
          StubFixtures.U3, new DisplayName(StubFixtures.U3, "의현", "007781"),
          StubFixtures.U4, new DisplayName(StubFixtures.U4, "방문자", "009000"));

  private final GuestDirectory guests;
  private final GuestRoomNames roomNames;

  public FixedDisplayNameResolver(GuestDirectory guests, GuestRoomNames roomNames) {
    this.guests = guests;
    this.roomNames = roomNames;
  }

  /**
   * 그 방 이름이 있는 비회원은 그 이름, 나머지는 {@link #resolve(Set)}와 같다 — 운영 해소기와 같은 순서다. 방 이름을 읽지 못하면 비회원은 이름 없이
   * 둔다.
   */
  @Override
  public Map<UUID, DisplayName> resolve(String roomId, Set<UUID> userIds) {
    Map<UUID, DisplayName> resolved = new HashMap<>();
    List<UUID> others = new ArrayList<>();
    for (UUID userId : userIds) {
      if (!NAMES.containsKey(userId)) {
        others.add(userId);
      }
    }
    try {
      resolved.putAll(roomNames.names(roomId, others));
    } catch (RuntimeException e) {
      // 운영 해소기와 같다 — 비회원은 방 사이에 공통인 명부 이름을 내지 않고 이름 없이 둔다.
      log.warn("guest room names unreadable cause={}", e.getClass().getName());
      Map<UUID, DisplayName> members = new HashMap<>(resolve(userIds));
      members.keySet().removeAll(guestNames(others).keySet());
      return Map.copyOf(members);
    }
    Set<UUID> rest = new HashSet<>(userIds);
    rest.removeAll(resolved.keySet());
    resolved.putAll(resolve(rest));
    return Map.copyOf(resolved);
  }

  /** 고정 사용자는 명부를 읽지 않는다 — 그들만 묻는 조회(대체 구현의 대부분)는 예전처럼 Redis를 타지 않는다. */
  @Override
  public Map<UUID, DisplayName> resolve(Set<UUID> userIds) {
    Map<UUID, DisplayName> resolved = new HashMap<>();
    List<UUID> others = new ArrayList<>();
    for (UUID userId : userIds) {
      DisplayName fixed = NAMES.get(userId);
      if (fixed != null) {
        resolved.put(userId, fixed);
      } else {
        others.add(userId);
      }
    }
    resolved.putAll(guestNames(others));
    return Map.copyOf(resolved);
  }

  /** 고정 사용자만 — 그 밖의 번호(비회원 포함)는 뺀다. */
  @Override
  public Map<UUID, DisplayName> resolveMembers(Set<UUID> userIds) {
    Map<UUID, DisplayName> resolved = new HashMap<>();
    for (UUID userId : userIds) {
      DisplayName fixed = NAMES.get(userId);
      if (fixed != null) {
        resolved.put(userId, fixed);
      }
    }
    return Map.copyOf(resolved);
  }

  private Map<UUID, DisplayName> guestNames(List<UUID> userIds) {
    try {
      return guests.names(userIds);
    } catch (RuntimeException e) {
      log.warn("guest directory unreadable cause={}", e.getClass().getName());
      return Map.of();
    }
  }
}
