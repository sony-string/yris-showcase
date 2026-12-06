package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.room.RoomVisibility;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 방 도메인 Redis 키 규약 — {@code cowatch:room:} 이름 공간.
 *
 * <p>열린 방 키와 요약·필터 집합·작품 집계·일련번호·보류 목록에는 TTL이 없다. 공유 노드의 축출 정책은 TTL이 붙은 키만 지우므로 정본이 축출되지 않는다. TTL이
 * 붙는 키는 생성 잠금처럼 잃어도 되는 것뿐이다.
 */
public final class RoomRedisKeys {

  static final String PREFIX = "cowatch:room:";
  static final String SUMMARY = PREFIX + "lobby:summary";
  static final String ANIME_COUNT = PREFIX + "lobby:anime-count";
  static final String ANIME_TITLE = PREFIX + "lobby:anime-title";
  static final String SEQ = PREFIX + "lobby:seq";
  static final String RECORD_PENDING = PREFIX + "record-pending";
  static final String RECONCILE_LOCK = PREFIX + "lobby:reconcile-lock";

  static final String ALL = "all";

  private RoomRedisKeys() {}

  static String info(String roomId) {
    return PREFIX + "room:" + roomId + ":info";
  }

  static String members(String roomId) {
    return PREFIX + "room:" + roomId + ":members";
  }

  static String kicked(String roomId) {
    return PREFIX + "room:" + roomId + ":kicked";
  }

  static String joinOrder(String roomId) {
    return PREFIX + "room:" + roomId + ":join-order";
  }

  /** 사용자의 비번방 입장 코드 시도 횟수 — 방이 아니라 사용자에 달려 모든 비번방을 합산한다. */
  static String joinAttempts(UUID userId) {
    return PREFIX + "join-attempts:" + userId;
  }

  /** 접속 IP의 비번방 입장 코드 시도 횟수 — 비회원 입장만 사용자 키와 함께 센다. 비회원 번호는 새로 받기 쉬워 번호 키만으로는 한도를 우회한다. */
  static String joinAttemptsByIp(String clientIp) {
    return PREFIX + "join-attempts-ip:" + clientIp;
  }

  static String createLock(UUID userId) {
    return PREFIX + "create-lock:" + userId;
  }

  static String viewers(String scope) {
    return PREFIX + "lobby:viewers:" + scope;
  }

  static String created(String scope) {
    return PREFIX + "lobby:created:" + scope;
  }

  /**
   * 방 하나가 드는 네 필터 — 전체·자기 공개 여부·자기 작품·작품×공개 여부.
   *
   * @param cowatchTitleId 방이 가리키는 같이보기 작품
   * @param visibility 방 종류
   */
  public static List<String> scopes(long cowatchTitleId, RoomVisibility visibility) {
    return List.of(
        scope(null, null),
        scope(null, visibility),
        scope(cowatchTitleId, null),
        scope(cowatchTitleId, visibility));
  }

  /**
   * 조건 하나에 맞는 필터 — 로비 목록이 고른 작품·방 종류로 읽을 집합을 정한다.
   *
   * @param cowatchTitleId 같이보기 작품. 없으면 전체
   * @param visibility 방 종류. 없으면 전체
   */
  static String scope(Long cowatchTitleId, RoomVisibility visibility) {
    String kind = visibility == null ? null : visibility.name().toLowerCase(Locale.ROOT);
    if (cowatchTitleId == null) {
      return kind == null ? ALL : kind;
    }
    String anime = "anime:" + cowatchTitleId;
    return kind == null ? anime : anime + ":" + kind;
  }
}
