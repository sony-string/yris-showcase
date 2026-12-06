package com.yris.cowatch.sync.repository;

/**
 * 동기화 키 규약 — 도메인 칸 {@code cowatch:sync:*}. 상태 hash·예약 zset 모두 TTL이 없다(공유 노드의 축출은 TTL 키만 지운다).
 *
 * <p>방 도메인의 방 상태 hash는 동기화 스크립트({@code sync-op})만 읽고, 그 문자열 규약을 이 도메인 상수로 둔다 — 방 도메인 저장소를 참조하지 않는다.
 * 두 규약이 같은지는 방 저장소 테스트가 본다.
 */
public final class SyncRedisKeys {

  static final String PREFIX = "cowatch:sync:";

  /** 방 도메인의 방 단위 키 접두. */
  static final String ROOM_CORE_ROOM_PREFIX = "cowatch:room:room:";

  /** 예약 — 멤버 {@code {roomId}:silence}, 점수 = 침묵 마감 시각(epoch ms). 방마다 최대 하나. */
  public static final String TIMERS = PREFIX + "timers";

  private SyncRedisKeys() {}

  /** 방의 기준 동기화 상태 hash. */
  public static String state(String roomId) {
    return PREFIX + "room:" + roomId + ":state";
  }

  /** 방 도메인의 방 상태 hash — {@code sync-op}이 {@code status}·{@code hostId}·{@code hostVersion}만 읽는다. */
  public static String roomInfo(String roomId) {
    return ROOM_CORE_ROOM_PREFIX + roomId + ":info";
  }
}
