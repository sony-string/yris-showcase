package com.yris.cowatch.chat.controller.external;

import com.yris.cowatch.chat.dto.api.external.response.ChatMessageResponse;
import com.yris.cowatch.chat.dto.api.external.response.ChatMessagesResponse;
import com.yris.cowatch.chat.dto.api.external.response.ChatSenderResponse;
import com.yris.cowatch.chat.dto.interdomain.query.RecentMessagesQuery;
import com.yris.cowatch.chat.dto.interdomain.result.ChatMessageResult;
import com.yris.cowatch.chat.service.ChatHistoryService;
import com.yris.cowatch.common.security.AuthenticatedUser;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 최근 대화 {@code GET /v1/rooms/{roomId}/messages}.
 *
 * <p>입장·재접속 때 채팅 목적지를 구독한 뒤 부른다. 응답은 캐시하지 않는다 — 구독 직전에 저장된 메시지를 담는 것이 이 조회의 목적이다.
 */
@RestController
public class ChatMessageController {

  private final ChatHistoryService historyService;

  public ChatMessageController(ChatHistoryService historyService) {
    this.historyService = historyService;
  }

  /**
   * 최근 대화를 준다.
   *
   * @param userId 요청한 사용자 — 그 방 참여자여야 한다
   * @param roomId 방
   */
  @GetMapping("/v1/rooms/{roomId}/messages")
  public ResponseEntity<ChatMessagesResponse> recent(
      @AuthenticatedUser UUID userId, @PathVariable String roomId) {
    var messages =
        historyService.recent(new RecentMessagesQuery(roomId, userId)).stream()
            .map(ChatMessageController::toResponse)
            .toList();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new ChatMessagesResponse(messages));
  }

  private static ChatMessageResponse toResponse(ChatMessageResult result) {
    return new ChatMessageResponse(
        result.messageId(),
        new ChatSenderResponse(result.userId(), result.nickname(), result.nicknameCode()),
        result.text(),
        result.requestId(),
        result.moderation(),
        result.kind());
  }
}
