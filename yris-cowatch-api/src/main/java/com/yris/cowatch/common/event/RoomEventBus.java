package com.yris.cowatch.common.event;

/**
 * 방의 모든 접속자(전 서버)에게 실시간 이벤트를 뿌린다 — 방 도메인이 정의하고 실시간 접속 기능이 서버 간 브리지로 구현한다. 봉투({@code eventId}·{@code
 * at})는 구현이 채운다.
 */
public interface RoomEventBus {

  /**
   * 이벤트를 보낸다. 브로커 확인을 기다리지 않는다.
   *
   * @param roomId 방
   * @param domain {@code room} · {@code sync} · {@code chat} — 클라이언트 목적지 {@code
   *     /topic/rooms/{roomId}/{domain}}
   * @param type 이벤트 이름(예: {@code chat.message})
   * @param payload 이벤트 본문
   */
  void publish(String roomId, String domain, String type, Object payload);
}
