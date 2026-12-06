package com.yris.cowatch.tierlist.controller.external;

import com.yris.cowatch.tierlist.dto.interdomain.command.TierChatCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.TierDragCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.TierMoveCommand;
import com.yris.cowatch.tierlist.service.TierChatService;
import com.yris.cowatch.tierlist.service.TierMoveService;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;
import tools.jackson.databind.JsonNode;

/**
 * 티어표 이동 {@code /app/tier-boards/{boardId}/move}·드래그 표시 {@code /app/tier-boards/{boardId}/drag}·채팅
 * {@code /app/tier-boards/{boardId}/chat}.
 *
 * <p>티어표 세션만 이 목적지로 보낼 수 있다(목적지 판정은 실시간 인터셉터가 핸들러 앞에서 한다). 본문을 {@code JsonNode}로 받아 칸의 JSON 타입을
 * 서비스가 직접 본다 — 문자열 칸에 온 숫자를 통과시키지 않게.
 */
@Controller
public class TierStompController {

  private final TierMoveService moveService;
  private final TierChatService chatService;

  public TierStompController(TierMoveService moveService, TierChatService chatService) {
    this.moveService = moveService;
    this.chatService = chatService;
  }

  /**
   * @param boardId 목적지의 티어표
   * @param sessionId 보낸 STOMP 세션
   * @param body 본문 JSON — 없으면 null
   */
  @MessageMapping("/tier-boards/{boardId}/move")
  public void move(
      @DestinationVariable String boardId,
      @Header("simpSessionId") String sessionId,
      @Payload(required = false) JsonNode body) {
    moveService.move(new TierMoveCommand(boardId, sessionId, body));
  }

  /**
   * @param boardId 목적지의 티어표
   * @param sessionId 보낸 STOMP 세션
   * @param body 본문 JSON — 없으면 null
   */
  @MessageMapping("/tier-boards/{boardId}/drag")
  public void drag(
      @DestinationVariable String boardId,
      @Header("simpSessionId") String sessionId,
      @Payload(required = false) JsonNode body) {
    moveService.drag(new TierDragCommand(boardId, sessionId, body));
  }

  /**
   * @param boardId 목적지의 티어표
   * @param sessionId 보낸 STOMP 세션
   * @param body 본문 JSON — 없으면 null
   */
  @MessageMapping("/tier-boards/{boardId}/chat")
  public void chat(
      @DestinationVariable String boardId,
      @Header("simpSessionId") String sessionId,
      @Payload(required = false) JsonNode body) {
    chatService.send(new TierChatCommand(boardId, sessionId, body));
  }

  /**
   * JSON이 아닌 본문 — 이동·채팅이면 거절을 알리고, 드래그면 조용히 버린다. 예외가 STOMP ERROR 프레임·연결 종료로 번지지 않게 여기서 멈춘다.
   *
   * @param sessionId 보낸 STOMP 세션
   * @param destination 보낸 목적지
   */
  @MessageExceptionHandler(MessageConversionException.class)
  public void unreadable(
      @Header("simpSessionId") String sessionId,
      @Header(value = "simpDestination", required = false) String destination) {
    if (destination != null && destination.endsWith("/move")) {
      moveService.rejectUnreadable(sessionId);
    } else if (destination != null && destination.endsWith("/chat")) {
      chatService.rejectUnreadable(sessionId);
    }
  }
}
