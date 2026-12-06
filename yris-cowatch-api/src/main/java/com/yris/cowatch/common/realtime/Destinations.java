package com.yris.cowatch.common.realtime;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 실시간 목적지 규칙 — 방 토픽 구독·방 전송·개인 큐 구독만 허용한다. 방 ID 모양이 틀린 목적지도 규칙 밖이다.
 *
 * <p>티어표 세션은 티어표 토픽 구독·티어표 전송·오류 큐 구독만 쓴다. 두 세션 종류의 목적지는 겹치지 않아, 한쪽 규칙이 다른 쪽 목적지를 받지 않는다.
 *
 * <p>개인 큐는 {@code /user/queue/errors}·{@code /user/queue/room} 둘뿐이다. 스프링은 개인 큐를 내장 브로커 안에서 {@code
 * /queue/errors-user{세션 id}}로 바꾸므로, {@code /queue/**}·{@code /topic/**} 직접 구독을 막지 않으면 남의 세션 큐를 구독할
 * 수 있다.
 */
public final class Destinations {

  /** 방 토픽 — {@code /topic/rooms/{roomId}/{room|sync|chat}}. */
  static final Pattern ROOM_TOPIC =
      Pattern.compile("^/topic/rooms/(r_[0-9a-f]{32})/(room|sync|chat)$");

  /** 방 전송 — {@code /app/rooms/{roomId}/{room|sync|chat}}. */
  static final Pattern ROOM_SEND =
      Pattern.compile("^/app/rooms/(r_[0-9a-f]{32})/(room|sync|chat)$");

  /** 티어표 토픽 — {@code /topic/tier-boards/{boardId}}. */
  static final Pattern TIER_TOPIC = Pattern.compile("^/topic/tier-boards/(t_[0-9a-f]{32})$");

  /** 티어표 전송 — {@code /app/tier-boards/{boardId}/{move|drag|chat}}. */
  static final Pattern TIER_SEND =
      Pattern.compile("^/app/tier-boards/(t_[0-9a-f]{32})/(move|drag|chat)$");

  /** 개인 거부 통지 큐. */
  public static final String USER_ERRORS = "/user/queue/errors";

  /** 개인 방 알림 큐(강퇴·한 세션 종료). */
  public static final String USER_ROOM = "/user/queue/room";

  private static final Set<String> USER_QUEUES = Set.of(USER_ERRORS, USER_ROOM);

  private Destinations() {}

  /**
   * @return 방 토픽이면 그 방 ID
   */
  public static Optional<String> subscribedRoom(String destination) {
    return group(ROOM_TOPIC, destination);
  }

  /**
   * @return 방 전송 목적지면 그 방 ID
   */
  public static Optional<String> sentRoom(String destination) {
    return group(ROOM_SEND, destination);
  }

  /**
   * 방 토픽·방 전송 목적지의 방 ID — 인터셉터·핸들러가 목적지에서 방을 꺼낼 때 쓴다.
   *
   * @return 규칙 안의 방 목적지가 아니면 null
   */
  public static String roomId(String destination) {
    return subscribedRoom(destination).or(() -> sentRoom(destination)).orElse(null);
  }

  /**
   * @return 허용된 개인 큐인지
   */
  public static boolean isUserQueue(String destination) {
    return destination != null && USER_QUEUES.contains(destination);
  }

  /**
   * @return 방의 알림 토픽 {@code /topic/rooms/{roomId}/room}
   */
  public static String roomTopic(String roomId) {
    return "/topic/rooms/" + roomId + "/room";
  }

  /**
   * @return 방의 그 도메인 토픽
   */
  public static String topic(String roomId, String domain) {
    return "/topic/rooms/" + roomId + "/" + domain;
  }

  /**
   * @return 티어표 토픽이면 그 티어표 ID
   */
  public static Optional<String> subscribedTierBoard(String destination) {
    return group(TIER_TOPIC, destination);
  }

  /**
   * @return 티어표 전송 목적지면 그 티어표 ID
   */
  public static Optional<String> sentTierBoard(String destination) {
    return group(TIER_SEND, destination);
  }

  /**
   * @return 티어표 토픽 {@code /topic/tier-boards/{boardId}}
   */
  public static String tierTopic(String boardId) {
    return "/topic/tier-boards/" + boardId;
  }

  private static Optional<String> group(Pattern pattern, String destination) {
    if (destination == null) {
      return Optional.empty();
    }
    Matcher matcher = pattern.matcher(destination);
    return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
  }
}
