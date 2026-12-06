package com.yris.cowatch.tierlist.controller.external;

import com.yris.cowatch.common.security.AuthenticatedUser;
import com.yris.cowatch.common.usage.VisitorIds;
import com.yris.cowatch.tierlist.dto.api.external.request.ReportTierCommentRequest;
import com.yris.cowatch.tierlist.dto.interdomain.command.ReportTierChatCommand;
import com.yris.cowatch.tierlist.service.TierChatService;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 티어표 채팅 신고 — 본문은 댓글 신고와 같다. 형식이 맞으면 결과와 관계없이 200 {@code {}}. */
@RestController
public class TierChatController {

  private final TierChatService chatService;

  public TierChatController(TierChatService chatService) {
    this.chatService = chatService;
  }

  @PostMapping("/v1/tier-boards/{boardId}/chat/{messageId}/reports")
  public ResponseEntity<Map<String, Object>> report(
      @PathVariable String boardId,
      @PathVariable String messageId,
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @RequestHeader(value = VisitorIds.HEADER, required = false) String visitorId,
      @Valid @RequestBody ReportTierCommentRequest body) {
    chatService.report(
        new ReportTierChatCommand(
            boardId,
            messageId,
            memberId,
            VisitorIds.parse(visitorId).orElse(null),
            body.reason(),
            body.reasonText()));
    return TierBoardController.ok(Map.of());
  }
}
