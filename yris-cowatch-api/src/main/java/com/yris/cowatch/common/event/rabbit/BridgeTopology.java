package com.yris.cowatch.common.event.rabbit;

/**
 * 브로커 자원의 이름 — 익스체인지 둘, 이 서버의 큐 셋, 방별·티어표별 라우팅 키.
 *
 * <p>모든 이름이 {@code cowatch.}로 시작한다. 브로커의 앱 사용자 권한이 그 접두 하나로 걸려 있어, 접두가 다른 자원은 선언·바인드가 거부된다.
 *
 * <p>큐 이름에 서버 식별자를 넣는다. 서버마다 자기 큐로 받고, 큐는 그 서버의 연결에 묶여(배타) 연결이 닫히면 함께 사라진다 — 재배포 때 옛 서버의 큐가 남아 쌓이지
 * 않는다.
 */
public final class BridgeTopology {

  /** 방 이벤트와 제어 명령이 지나는 토픽 익스체인지. */
  public static final String ROOMS_EXCHANGE = "cowatch.rooms";

  /** 실시간 큐가 버린 메시지가 가는 익스체인지 — 버린 수를 서버별로 세는 데만 쓴다. */
  public static final String DROPPED_EXCHANGE = "cowatch.bridge.dropped";

  private static final String REALTIME_KEY_PREFIX = "room.";
  private static final String CONTROL_KEY_PREFIX = "control.room.";
  private static final String TIER_KEY_PREFIX = "tier.";

  /** 티어표 ID 접두 — 방 ID({@code r_})와 겹치지 않아 바인딩 참조 수를 같은 표에서 센다. */
  static final String TIER_ID_PREFIX = "t_";

  private final String instanceId;

  public BridgeTopology(String instanceId) {
    this.instanceId = instanceId;
  }

  /** 이 서버의 식별자 — 메시지의 {@code origin}이자 버린 메시지의 라우팅 키. */
  public String instanceId() {
    return instanceId;
  }

  public String realtimeQueue() {
    return "cowatch.bridge." + instanceId + ".realtime";
  }

  public String controlQueue() {
    return "cowatch.bridge." + instanceId + ".control";
  }

  public String droppedQueue() {
    return "cowatch.bridge." + instanceId + ".dropped";
  }

  public static String realtimeKey(String roomId) {
    return REALTIME_KEY_PREFIX + roomId;
  }

  public static String controlKey(String roomId) {
    return CONTROL_KEY_PREFIX + roomId;
  }

  /** 티어표 이벤트 라우팅 키 — 실시간 큐로만 받는다(제어 명령이 없다). */
  public static String tierKey(String boardId) {
    return TIER_KEY_PREFIX + boardId;
  }

  /**
   * @return 바인딩 대상 ID가 티어표인지 — 아니면 방이다
   */
  static boolean isTierBoard(String id) {
    return id.startsWith(TIER_ID_PREFIX);
  }

  /**
   * @return 티어표 라우팅 키가 가리키는 티어표, 모양이 다르면 null
   */
  static String boardOfTierKey(String routingKey) {
    return strip(routingKey, TIER_KEY_PREFIX);
  }

  /**
   * @return 실시간 라우팅 키가 가리키는 방, 모양이 다르면 null
   */
  static String roomOfRealtimeKey(String routingKey) {
    return strip(routingKey, REALTIME_KEY_PREFIX);
  }

  /**
   * @return 제어 라우팅 키가 가리키는 방, 모양이 다르면 null
   */
  static String roomOfControlKey(String routingKey) {
    return strip(routingKey, CONTROL_KEY_PREFIX);
  }

  private static String strip(String routingKey, String prefix) {
    if (routingKey == null
        || !routingKey.startsWith(prefix)
        || routingKey.length() == prefix.length()) {
      return null;
    }
    return routingKey.substring(prefix.length());
  }
}
