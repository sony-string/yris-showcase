package com.yris.cowatch.common.event;

import com.yris.cowatch.common.realtime.ControlCommandHandler;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 서버 한 대 제어 발행 — 브로커 없이 이 서버의 로컬 표에만 집행한다.
 *
 * <p>대체 구현이다({@code stub} 프로파일 전용). 그 밖의 프로파일은 브로커로 내보내고 확인을 기다리는 구현을 쓴다 — 여기서는 다른 서버에 닿지 않는다.
 */
@Component
@Profile("stub")
public class LocalControlPublisher implements ControlPublisher {

  private final ControlCommandHandler handler;

  public LocalControlPublisher(ControlCommandHandler handler) {
    this.handler = handler;
  }

  @Override
  public void publishRevoke(String roomId, UUID userId) {
    handler.revoke(roomId, userId);
  }

  @Override
  public void publishEnd(String roomId, RoomEndedEnvelope envelope) {
    handler.end(roomId, envelope);
  }
}
