package com.yris.cowatch.common.event;

import com.yris.cowatch.common.realtime.ControlCommandHandler;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 구독 회수 — 이 서버의 그 사용자 연결들에서 그 방 구독을 브로커 없이 먼저 거두고(세션마다 {@code you-were-kicked}), 다른 서버 몫은 제어 발행으로
 * 보낸다. 발행 예외는 그대로 던진다 — 강퇴 요청이 실패로 끝나야 호출자가 다시 보낸다.
 */
@Component
public class SessionControlImpl implements SessionControl {

  private final ControlCommandHandler handler;
  private final ControlPublisher publisher;

  public SessionControlImpl(ControlCommandHandler handler, ControlPublisher publisher) {
    this.handler = handler;
    this.publisher = publisher;
  }

  @Override
  public void revoke(String roomId, UUID userId) {
    handler.revoke(roomId, userId);
    publisher.publishRevoke(roomId, userId);
  }
}
