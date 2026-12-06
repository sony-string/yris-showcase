package com.yris.cowatch.presence.repository;

/**
 * 접속 상태 키 규약 — 도메인 칸 {@code cowatch:presence:*}. 접속·타이머·버전 키에는 TTL이 없고 잠금 두 키만 수명이 있다.
 *
 * <p>방 도메인의 키 두 개(방 상태 hash·입장 순서)는 읽기만 하고, 그 문자열 규약을 이 도메인 상수로 둔다 — 방 도메인 저장소를 참조하지 않는다. 두 규약이
 * 같은지는 방 저장소 테스트가 본다.
 */
public final class PresenceRedisKeys {

  static final String PREFIX = "cowatch:presence:";

  /** 방 단위 키 접두 — 죽은 서버 정리 스크립트가 방마다 키 이름을 만든다. */
  static final String ROOM_PREFIX = PREFIX + "room:";

  /** 서버 단위 색인 키 접두. */
  static final String INSTANCE_PREFIX = PREFIX + "instance:";

  /** 방 도메인의 방 단위 키 접두. */
  static final String ROOM_CORE_ROOM_PREFIX = "cowatch:room:room:";

  /** 접속 상태 키가 있는 방 ID — 1분 대조의 색인. */
  public static final String ROOMS = PREFIX + "rooms";

  /** 타이머 원소({@code grace:}·{@code empty:}·{@code vc:}·{@code stale:} + 방 ID) → 마감 epoch ms. */
  public static final String TIMERS = PREFIX + "timers";

  /** 서버 생존 점수 — instanceId → 마지막 생존 갱신 epoch ms. */
  public static final String INSTANCES = PREFIX + "instances";

  /** 1분 대조를 한 대만 돌리는 잠금. */
  public static final String RECONCILE_LOCK = PREFIX + "reconcile-lock";

  private PresenceRedisKeys() {}

  /** 방 처리 잠금 — 유예·빈 방 원소를 처리하는 동안 잡는다. */
  public static String timerLock(String roomId) {
    return room(roomId, "timer-lock");
  }

  /** 방 도메인의 방 상태 hash. */
  public static String roomInfo(String roomId) {
    return ROOM_CORE_ROOM_PREFIX + roomId + ":info";
  }

  /** 방 도메인의 입장 순서 zset. */
  public static String joinOrder(String roomId) {
    return ROOM_CORE_ROOM_PREFIX + roomId + ":join-order";
  }

  static String users(String roomId) {
    return room(roomId, "users");
  }

  static String conns(String roomId) {
    return room(roomId, "conns");
  }

  /** 채팅 전용 연결 집계 — userId → 그 사용자의 그 방 채팅 전용 연결 수. 판정 스크립트는 읽지 않는다. */
  static String webUsers(String roomId) {
    return room(roomId, "web-users");
  }

  /** 채팅 전용 연결 기록 — connectionId → {@code userId|instanceId}. */
  static String webConns(String roomId) {
    return room(roomId, "web-conns");
  }

  /** 첫 연결 시각 — userId → 그 방 연결 수가 0에서 1이 된 epoch ms(확장·채팅 전용 합산). 체류시간 사건(FDH-352)만 읽는다. */
  static String since(String roomId) {
    return room(roomId, "since");
  }

  /**
   * 비회원 표시 — 이 방에 확장으로 연결한 적 있는 비회원 userId. 연결 때 토큰 종류로 적고 방 키 청소 때 지운다. 빈 방 판정·방장 위임은 확장 연결 중 여기
   * 없는 사용자(회원)만 센다.
   */
  static String guests(String roomId) {
    return room(roomId, "guests");
  }

  static String hostGrace(String roomId) {
    return room(roomId, "host-grace");
  }

  /** 복구 표시 — 지금 방장과 어긋나 지워진 유예의 방장 버전 → 부재 방장. */
  static String hostStale(String roomId) {
    return room(roomId, "host-stale");
  }

  static String viewerCountLock(String roomId) {
    return room(roomId, "viewer-count-lock");
  }

  static String published(String roomId) {
    return room(roomId, "published");
  }

  static String memberVersion(String roomId) {
    return room(roomId, "member-version");
  }

  /** 서버 색인 — 그 서버의 {@code roomId|connectionId} 쌍. */
  public static String instanceConns(String instanceId) {
    return INSTANCE_PREFIX + instanceId + ":conns";
  }

  /** 서버 채팅 전용 색인 — 그 서버의 채팅 전용 연결 {@code roomId|connectionId} 쌍. */
  public static String instanceWebConns(String instanceId) {
    return INSTANCE_PREFIX + instanceId + ":web-conns";
  }

  private static String room(String roomId, String kind) {
    return ROOM_PREFIX + roomId + ":" + kind;
  }
}
