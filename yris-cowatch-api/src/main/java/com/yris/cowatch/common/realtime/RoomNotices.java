package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.exception.ErrorCode;
import com.yris.cowatch.common.web.StompErrors;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 한 세션에만 가는 알림 — 거부 통지({@code /user/queue/errors}), 방 알림({@code /user/queue/room}의 {@code
 * you-were-kicked}·{@code room.ended}), 구독 RECEIPT, CONNECT 거부 ERROR.
 *
 * <p>사용자 단위가 아니라 세션 단위로 보낸다 — 같은 사용자의 다른 기기에 남의 거부·알림이 뜨지 않게. 거부 통지는 로그를 남기지 않는다.
 *
 * <p>메시지 전송 빈은 늦게 받는다 — 인바운드 인터셉터가 이 빈을 쓰고, 인바운드 채널을 만드는 동안 인터셉터가 만들어진다.
 */
@Component
public class RoomNotices {

  /** 강퇴 알림 이름. */
  static final String YOU_WERE_KICKED = "you-were-kicked";

  private final SimpMessageSendingOperations messaging;
  private final StompErrors errors;
  private final MessageChannel clientOutboundChannel;
  private final SocketTable sockets;
  private final Clock clock;
  private final JsonMapper jsonMapper;

  public RoomNotices(
      @Lazy SimpMessageSendingOperations messaging,
      @Lazy StompErrors errors,
      @Lazy @Qualifier("clientOutboundChannel") MessageChannel clientOutboundChannel,
      SocketTable sockets,
      Clock clock,
      JsonMapper jsonMapper) {
    this.messaging = messaging;
    this.errors = errors;
    this.clientOutboundChannel = clientOutboundChannel;
    this.sockets = sockets;
    this.clock = clock;
    this.jsonMapper = jsonMapper;
  }

  /** 거부 통지 — 보낸 목적지와 {@code x-request-id}(SEND일 때)를 되돌려 준다. */
  void error(String sessionId, ErrorCode errorCode, String destination, String requestId) {
    errors.sendToSession(sessionId, errorCode, destination, requestId);
  }

  /** 그 세션에 {@code you-were-kicked}. */
  void youWereKicked(String sessionId, String roomId) {
    toSession(sessionId, EventEnvelope.of(YOU_WERE_KICKED, roomId, Map.of(), clock));
  }

  /** 그 세션에 사유 없는 {@code room.ended} — 재확인·감사처럼 사유를 모르는 경로. */
  void roomEndedWithoutReason(String sessionId, String roomId) {
    toSession(
        sessionId,
        EventEnvelope.of(
            RoomEndedEnvelope.TYPE, roomId, new RoomEndedEnvelope.Payload(null), clock));
  }

  /** 그 세션에 받은 종료 봉투 그대로. */
  void roomEnded(String sessionId, RoomEndedEnvelope envelope) {
    toSession(sessionId, envelope.toWire());
  }

  /** 방 알림 토픽으로 종료 봉투 그대로. */
  void broadcastEnded(RoomEndedEnvelope envelope) {
    messaging.convertAndSend(Destinations.roomTopic(envelope.roomId()), envelope.toWire());
  }

  /**
   * 구독 RECEIPT — 단순 브로커가 등록한 뒤에만 부른다. 소켓 표에 넘긴다고 적어, 바로 뒤 DISCONNECT의 RECEIPT가 먼저 쓰여도 이것을 쓴 뒤에 소켓이
   * 닫히게 한다.
   */
  void receipt(String sessionId, String receiptId) {
    sockets.receiptQueued(sessionId, receiptId);
    StompHeaderAccessor receipt = StompHeaderAccessor.create(StompCommand.RECEIPT);
    receipt.setReceiptId(receiptId);
    receipt.setSessionId(sessionId);
    clientOutboundChannel.send(
        MessageBuilder.createMessage(new byte[0], receipt.getMessageHeaders()));
  }

  /**
   * CONNECT 거부 ERROR — 헤더 {@code message} = 슬러그, {@code content-type: application/json}, 본문
   * ProblemDetail({@code destination}·{@code requestId} null). 스프링이 ERROR를 보낸 뒤 1002로 닫는다.
   */
  void connectRejected(String sessionId, ErrorCode errorCode) {
    StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
    error.setMessage(errorCode.slug());
    error.setContentType(MimeTypeUtils.APPLICATION_JSON);
    error.setSessionId(sessionId);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("type", errorCode.slug());
    body.put("title", errorCode.title());
    body.put("status", errorCode.status().value());
    body.put("detail", null);
    body.put("destination", null);
    body.put("requestId", null);
    clientOutboundChannel.send(
        MessageBuilder.createMessage(
            jsonMapper.writeValueAsBytes(body), error.getMessageHeaders()));
  }

  private void toSession(String sessionId, EventEnvelope envelope) {
    SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
    headers.setSessionId(sessionId);
    headers.setLeaveMutable(true);
    messaging.convertAndSendToUser(sessionId, "/queue/room", envelope, headers.getMessageHeaders());
  }
}
