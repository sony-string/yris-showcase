package com.yris.cowatch.common.event;

import tools.jackson.databind.JsonNode;

/**
 * 받는 서버에서 채팅 원소를 그 서버 구독자에게 내보낸다 — 브리지가 {@code chat} 도메인 이벤트를 받으면 봉투를 벗긴 원소로 부르고, 채팅이 구현한다. 100ms
 * 묶음은 구현 쪽 몫이다.
 *
 * <p>방 담당이 인터페이스와 받는 즉시 보내는 기본 구현({@link PassThroughChatDelivery})을 두고 채팅이 교체한다. 브리지 소비 스레드(대체 경로는
 * 발행 스레드)에서 불리므로 구현은 스레드 안전해야 하고, 예외는 부른 쪽이 잡아 지표로 남긴 뒤 다음으로 넘어간다.
 */
public interface ChatDelivery {

  /**
   * 원소 하나를 넘긴다. 바로 돌아간다.
   *
   * @param roomId 방
   * @param element 실시간 채팅 배열의 원소 하나 — 실제 경로는 브로커에서 읽은 값, 대체 경로는 발행 객체를 한 번 바꾼 JSON 트리
   */
  void deliver(String roomId, JsonNode element);

  /**
   * 그 방에 쌓아 둔 원소를 지금 내보낸다 — 방 종료 알림을 보내기 직전에 불린다. 쌓아 두고 나중에 보내는 구현은, 돌아온 뒤에 그 방 원소를 더 내보내지 않아야
   * 한다(내보내는 중이던 것도 돌아오기 전에 끝낸다). 그러지 않으면 종료 알림 뒤, 구독을 거두기 전에 그 방 채팅이 나간다. 받는 대로 보내는 구현은 할 일이 없다.
   *
   * @param roomId 끝나는 방
   */
  default void flushRoom(String roomId) {}
}
