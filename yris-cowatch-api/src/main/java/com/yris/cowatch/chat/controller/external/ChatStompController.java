package com.yris.cowatch.chat.controller.external;

import com.yris.cowatch.chat.dto.interdomain.command.SendChatCommand;
import com.yris.cowatch.chat.service.ChatErrorCode;
import com.yris.cowatch.chat.service.ChatException;
import com.yris.cowatch.chat.service.ChatSendService;
import com.yris.cowatch.common.realtime.ConnectionInfo;
import com.yris.cowatch.common.web.StompErrors;
import java.security.Principal;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.JsonNode;

/**
 * 채팅 전송 {@code /app/rooms/{roomId}/chat}.
 *
 * <p>"이 연결이 그 방을 구독 중"인지는 방 담당 인터셉터가 핸들러 앞에서 확인하고, 참여 권한은 {@link ChatSendService#send}가 전송마다 다시 본다.
 */
@Slf4j
@Controller
public class ChatStompController {

  private final ChatSendService sendService;
  private final StompErrors stompErrors;

  public ChatStompController(ChatSendService sendService, StompErrors stompErrors) {
    this.sendService = sendService;
    this.stompErrors = stompErrors;
  }

  /**
   * 채팅 한 건을 받는다.
   *
   * <p>본문을 {@code JsonNode}로 받는 이유는 {@code {"text": 1}}을 거부하기 위해서다 — 문자열 필드로 바로 받으면 Jackson이 숫자를
   * 문자열로 바꿔 통과시킨다. {@code text}가 없거나 문자열이 아니면 null로 넘겨 서비스가 권한 확인 뒤 거부한다. 메시지 종류 {@code kind}는 없거나
   * null이면 null로, 문자열이 아니면 JSON 표기 그대로 넘겨 서비스가 같은 자리에서 거부한다. 그 밖의 필드(작성자·messageId 등)는 읽지 않는다.
   *
   * @param roomId 목적지의 방
   * @param user 연결의 사용자 — 작성자는 이 값으로만 정한다
   * @param sessionId 보낸 STOMP 세션
   * @param requestId 보낸 {@code x-request-id} — 형식 검증은 서비스 몫이라 여기서는 그대로 넘긴다
   * @param body 본문 JSON — 없거나 객체가 아니면 {@code text} 없음으로 넘긴다
   * @param sessionAttributes 연결의 세션 속성 — 클라이언트 IP와 이용 사건 기록 문맥을 읽는다
   */
  @MessageMapping("/rooms/{roomId}/chat")
  public void send(
      @DestinationVariable String roomId,
      Principal user,
      @Header("simpSessionId") String sessionId,
      @Header(value = "x-request-id", required = false) String requestId,
      @Payload(required = false) JsonNode body,
      @Header("simpSessionAttributes") Map<String, Object> sessionAttributes) {
    JsonNode text = body == null || !body.isObject() ? null : body.get("text");
    JsonNode kind = body == null || !body.isObject() ? null : body.get("kind");
    sendService.send(
        new SendChatCommand(
            roomId,
            UUID.fromString(user.getName()),
            sessionId,
            requestId,
            text != null && text.isString() ? text.asString() : null,
            kind == null || kind.isNull()
                ? null
                : kind.isString() ? kind.asString() : kind.toString(),
            ConnectionInfo.from(sessionAttributes).clientIp(),
            ConnectionInfo.usage(sessionAttributes)));
  }

  /**
   * 거부를 보낸 세션에만 통지한다. 핸들러 예외가 STOMP ERROR 프레임·연결 종료로 번지지 않게 여기서 멈춘다.
   *
   * <p>JSON이 아닌 본문은 인자 변환 단계의 {@link MessageConversionException}으로 온다. 방 참여 판정이 Redis·DB 장애로 실패하면
   * {@link DataAccessException}으로, Redis에 없는 방을 RDS에서 되살리다 연결을 얻지 못하면 {@link
   * TransactionException}으로 온다. 둘 다 저장 실패와 같은 {@link ChatErrorCode#UNAVAILABLE}로 알리고, 원인은 본문 없이
   * WARN으로 남긴다.
   *
   * @param e 채팅 거부, 본문 변환 실패 또는 방 판정의 저장소 장애
   * @param roomId 목적지의 방
   * @param user 연결의 사용자
   * @param sessionId 보낸 STOMP 세션
   * @param requestId 보낸 {@code x-request-id} — 없었으면 null 그대로 돌려준다
   */
  @MessageExceptionHandler({
    ChatException.class,
    MessageConversionException.class,
    DataAccessException.class,
    TransactionException.class
  })
  public void reject(
      Exception e,
      @DestinationVariable String roomId,
      Principal user,
      @Header("simpSessionId") String sessionId,
      @Header(value = "x-request-id", required = false) String requestId) {
    ChatErrorCode errorCode =
        switch (e) {
          case ChatException rejected -> rejected.errorCode();
          case DataAccessException unavailable -> unavailable(roomId, user, requestId, e);
          case TransactionException unavailable -> unavailable(roomId, user, requestId, e);
          default -> ChatErrorCode.INVALID_REQUEST;
        };
    stompErrors.sendToSession(sessionId, errorCode, "/app/rooms/" + roomId + "/chat", requestId);
  }

  private static ChatErrorCode unavailable(
      String roomId, Principal user, String requestId, Exception e) {
    log.warn(
        "chat room check failed roomId={} userId={} requestId={} cause={}",
        roomId,
        user == null ? null : user.getName(),
        requestId,
        e.toString());
    return ChatErrorCode.UNAVAILABLE;
  }
}
