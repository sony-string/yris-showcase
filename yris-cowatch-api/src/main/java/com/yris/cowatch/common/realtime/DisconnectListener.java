package com.yris.cowatch.common.realtime;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * 끊김 리스너 — 연결이 어떤 경로로든 닫히면 로컬 표에서 빼고 끊김 훅·{@code release}를 부른다.
 *
 * <p>클라이언트 DISCONNECT 프레임과 소켓 닫힘의 합성 DISCONNECT도 같은 정리를 부른다 — 로컬 표 제거가 멱등이라 훅은 한 번이다.
 */
@Component
public class DisconnectListener {

  private final RoomSubscriptions subscriptions;
  private final TierSessions tierSessions;

  public DisconnectListener(RoomSubscriptions subscriptions, TierSessions tierSessions) {
    this.subscriptions = subscriptions;
    this.tierSessions = tierSessions;
  }

  /** 방 세션 표에 없는 티어표 세션은 방 정리가 아무것도 하지 않고, 티어표 세션 표에서만 빠진다. */
  @EventListener
  void onDisconnect(SessionDisconnectEvent event) {
    subscriptions.disconnect(event.getSessionId());
    tierSessions.disconnect(event.getSessionId());
  }
}
