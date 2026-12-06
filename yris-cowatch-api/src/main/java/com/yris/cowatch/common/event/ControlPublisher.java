package com.yris.cowatch.common.event;

import java.util.UUID;

/**
 * 방 구독 거두기 제어 발행 — 강퇴 회수·방 종료를 모든 서버에 알린다. 실시간 이벤트 발행과 달리 브로커 확인을 기다린다.
 *
 * <p>방 종료의 {@link #publishEnd}는 종료 처리(빈 방·회차 완료 종료)가 부른다.
 */
public interface ControlPublisher {

  /**
   * 그 사용자의 그 방 구독을 모든 서버에서 거두게 한다.
   *
   * @throws RuntimeException 발행하지 못했으면
   */
  void publishRevoke(String roomId, UUID userId);

  /**
   * 그 방 구독자에게 종료 알림을 보낸 뒤 그 방 구독을 모든 서버에서 거두게 한다.
   *
   * @throws RuntimeException 발행하지 못했으면
   */
  void publishEnd(String roomId, RoomEndedEnvelope envelope);
}
