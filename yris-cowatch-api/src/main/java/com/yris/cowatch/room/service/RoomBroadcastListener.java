package com.yris.cowatch.room.service;

import com.yris.cowatch.common.event.MemberKicked;
import com.yris.cowatch.common.event.RoomEventBus;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 방 사건을 방 안 접속자에게 알린다 — 강퇴는 {@code room.member-kicked {userId}}.
 *
 * <p>강퇴 요청 스레드에서 세션 회수보다 먼저 돈다(동기 리스너). 발행은 브로커 확인을 기다리지 않는다. 이 리스너의 예외는 사건 발행기의 오류 처리기가 삼키고 ERROR로
 * 남기므로, 다른 리스너(기록)와 뒤이은 회수는 그대로 진행된다.
 */
@Component
public class RoomBroadcastListener {

  private final RoomEventBus events;

  public RoomBroadcastListener(RoomEventBus events) {
    this.events = events;
  }

  @EventListener
  void onKicked(MemberKicked kicked) {
    events.publish(
        kicked.roomId(), "room", "room.member-kicked", new MemberKickedPayload(kicked.userId()));
  }

  /**
   * {@code room.member-kicked} 본문.
   *
   * @param userId 강퇴된 사용자
   */
  record MemberKickedPayload(UUID userId) {}
}
