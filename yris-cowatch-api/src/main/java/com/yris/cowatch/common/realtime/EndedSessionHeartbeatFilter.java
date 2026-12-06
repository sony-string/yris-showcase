package com.yris.cowatch.common.realtime;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;

/**
 * 아웃바운드 — 끝난 세션으로 가는 서버 하트비트를 버려 끊김 ERROR를 지킨다.
 *
 * <p>단순 브로커의 하트비트 작업은 읽기 시간 초과로 세션을 끝내고({@code DISCONNECT_ACK} → ERROR {@code Session closed.} 뒤
 * 1002) 같은 차례에 그 세션으로 하트비트를 한 번 더 보낸다. 둘이 서로 다른 송신 스레드에서 겹치면 ERROR가 세션 송신 버퍼에 들어간 채 닫기가 먼저 끝나
 * 클라이언트에 닿지 않는다(닫기는 버퍼를 비우지 않는다). 두 메시지는 하트비트 작업 스레드에서 이 순서로 채널에 들어오므로, {@code DISCONNECT_ACK}를 본
 * 세션을 닫는 중으로 표시하고 뒤따르는 하트비트를 버린다.
 *
 * <p>클라이언트 DISCONNECT에 receipt가 있으면 스프링은 RECEIPT만 보내고 소켓을 열어 둔다 — 소켓 표에 그 receipt를 적어 그 RECEIPT를 쓴
 * 직후 닫게 한다.
 *
 * <p>빈으로 올리지 않는다 — 채널 인터셉터 빈은 모두 인바운드 채널에 붙는다.
 */
final class EndedSessionHeartbeatFilter implements ChannelInterceptor {

  private final SocketTable sockets;

  EndedSessionHeartbeatFilter(SocketTable sockets) {
    this.sockets = sockets;
  }

  @Override
  public Message<?> preSend(Message<?> message, MessageChannel channel) {
    MessageHeaders headers = message.getHeaders();
    SimpMessageType type = SimpMessageHeaderAccessor.getMessageType(headers);
    String sessionId = SimpMessageHeaderAccessor.getSessionId(headers);
    if (sessionId == null) {
      return message;
    }
    if (type == SimpMessageType.DISCONNECT_ACK) {
      String receipt = disconnectReceipt(headers);
      if (receipt != null) {
        sockets.closeAfterReceipt(sessionId, receipt);
      }
      sockets.markClosing(sessionId, null);
      return message;
    }
    if (type == SimpMessageType.HEARTBEAT && sockets.isClosing(sessionId)) {
      return null;
    }
    return message;
  }

  /** 클라이언트 DISCONNECT에 붙은 receipt — 스프링은 그 DISCONNECT를 끝냄 응답 헤더에 싣는다. 하트비트 끊김의 끝냄 응답에는 없다. */
  private static String disconnectReceipt(MessageHeaders headers) {
    Object disconnect = headers.get(SimpMessageHeaderAccessor.DISCONNECT_MESSAGE_HEADER);
    return disconnect instanceof Message<?> frame
        ? StompHeaderAccessor.wrap(frame).getReceipt()
        : null;
  }
}
