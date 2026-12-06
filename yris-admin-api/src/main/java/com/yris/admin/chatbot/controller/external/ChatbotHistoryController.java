package com.yris.admin.chatbot.controller.external;

import com.yris.admin.chatbot.dto.api.external.response.ChatbotConversationDetailResponse;
import com.yris.admin.chatbot.dto.api.external.response.ChatbotConversationPageResponse;
import com.yris.admin.chatbot.dto.api.external.response.ChatbotConversationRowResponse;
import com.yris.admin.chatbot.dto.api.external.response.ChatbotOwnerResponse;
import com.yris.admin.chatbot.dto.api.external.response.ChatbotTurnDetailResponse;
import com.yris.admin.chatbot.dto.api.external.response.ChatbotTurnPageResponse;
import com.yris.admin.chatbot.dto.api.external.response.ChatbotTurnRowResponse;
import com.yris.admin.chatbot.dto.interdomain.query.ChatbotConversationPageQuery;
import com.yris.admin.chatbot.dto.interdomain.query.ChatbotTurnPageQuery;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotConversationDetailResult;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotConversationPageResult;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotConversationPageResult.Conversation;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotTurnDetailResult;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotTurnPageResult;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotTurnPageResult.Owner;
import com.yris.admin.chatbot.dto.interdomain.result.ChatbotTurnPageResult.Turn;
import com.yris.admin.chatbot.service.ChatbotHistoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 챗봇 기록 조회의 HTTP 경계 — 턴·대화 목록과 상세(ARCH-FDH-356 §5). 읽기만 하고 기록하지 않는다.
 *
 * <p>파라미터와 경로 식별자를 문자열 그대로 service로 넘긴다 — 형식 위반이 프레임워크에서 끊기면 카탈로그 슬러그({@code invalid-query}·{@code
 * not-found})를 잃는다.
 */
@RestController
@RequestMapping("/v1/chatbot")
public class ChatbotHistoryController {

  private final ChatbotHistoryService chatbotHistoryService;

  public ChatbotHistoryController(ChatbotHistoryService chatbotHistoryService) {
    this.chatbotHistoryService = chatbotHistoryService;
  }

  /** 턴 목록 — 최신 턴부터 {@code size}개(최대 50). */
  @GetMapping("/turns")
  public ChatbotTurnPageResponse turns(
      @RequestParam(name = "animeId", required = false) String animeId,
      @RequestParam(name = "ownerId", required = false) String ownerId,
      @RequestParam(name = "result", required = false) String result,
      @RequestParam(name = "from", required = false) String from,
      @RequestParam(name = "to", required = false) String to,
      @RequestParam(name = "cursor", required = false) String cursor,
      @RequestParam(name = "size", required = false) String size) {
    ChatbotTurnPageResult page =
        chatbotHistoryService.turns(
            new ChatbotTurnPageQuery(animeId, ownerId, result, from, to, cursor, size));
    return new ChatbotTurnPageResponse(
        page.items().stream().map(ChatbotHistoryController::turnRow).toList(), page.nextCursor());
  }

  /** 턴 상세(펼칠 때). */
  @GetMapping("/turns/{turnId}")
  public ChatbotTurnDetailResponse turn(@PathVariable String turnId) {
    ChatbotTurnDetailResult detail = chatbotHistoryService.turn(turnId);
    Turn turn = detail.turn();
    return new ChatbotTurnDetailResponse(
        turn.turnId(),
        turn.createdAt(),
        turn.animeId(),
        turn.animeTitle(),
        turn.episodeCut(),
        turn.question(),
        turn.result(),
        owner(turn.owner()),
        turn.conversationId(),
        turn.totalTokens(),
        detail.answer(),
        detail.evidence(),
        detail.episodeCutBasis(),
        new ChatbotTurnDetailResponse.Tokens(
            detail.tokens().prompt(),
            detail.tokens().cached(),
            detail.tokens().completion(),
            detail.tokens().reasoning(),
            detail.tokens().embedding()),
        detail.costUsdMicro(),
        detail.firstSentenceMs(),
        detail.durationMs(),
        detail.traceId(),
        detail.model(),
        detail.promptVersion());
  }

  /** 대화 목록 — 마지막 턴이 최근인 대화부터 {@code size}개(최대 50). */
  @GetMapping("/conversations")
  public ChatbotConversationPageResponse conversations(
      @RequestParam(name = "animeId", required = false) String animeId,
      @RequestParam(name = "ownerId", required = false) String ownerId,
      @RequestParam(name = "from", required = false) String from,
      @RequestParam(name = "to", required = false) String to,
      @RequestParam(name = "cursor", required = false) String cursor,
      @RequestParam(name = "size", required = false) String size) {
    ChatbotConversationPageResult page =
        chatbotHistoryService.conversations(
            new ChatbotConversationPageQuery(animeId, ownerId, from, to, cursor, size));
    return new ChatbotConversationPageResponse(
        page.items().stream().map(ChatbotHistoryController::conversationRow).toList(),
        page.nextCursor());
  }

  /** 대화 정보와 턴 전부(시간순). */
  @GetMapping("/conversations/{conversationId}")
  public ChatbotConversationDetailResponse conversation(@PathVariable String conversationId) {
    ChatbotConversationDetailResult detail = chatbotHistoryService.conversation(conversationId);
    Conversation conversation = detail.conversation();
    return new ChatbotConversationDetailResponse(
        conversation.conversationId(),
        conversation.title(),
        conversation.animeId(),
        conversation.animeTitle(),
        conversation.createdAt(),
        conversation.lastTurnAt(),
        conversation.lastQuestion(),
        conversation.turnCount(),
        owner(conversation.owner()),
        detail.totalTokens(),
        detail.costUsdMicro(),
        detail.turns().stream()
            .map(
                item -> {
                  Turn turn = item.turn();
                  return new ChatbotConversationDetailResponse.Turn(
                      turn.turnId(),
                      turn.createdAt(),
                      turn.animeId(),
                      turn.animeTitle(),
                      turn.episodeCut(),
                      turn.question(),
                      turn.result(),
                      owner(turn.owner()),
                      turn.conversationId(),
                      turn.totalTokens(),
                      item.answer());
                })
            .toList());
  }

  private static ChatbotTurnRowResponse turnRow(Turn turn) {
    return new ChatbotTurnRowResponse(
        turn.turnId(),
        turn.createdAt(),
        turn.animeId(),
        turn.animeTitle(),
        turn.episodeCut(),
        turn.question(),
        turn.result(),
        owner(turn.owner()),
        turn.conversationId(),
        turn.totalTokens());
  }

  private static ChatbotConversationRowResponse conversationRow(Conversation conversation) {
    return new ChatbotConversationRowResponse(
        conversation.conversationId(),
        conversation.title(),
        conversation.animeId(),
        conversation.animeTitle(),
        conversation.createdAt(),
        conversation.lastTurnAt(),
        conversation.lastQuestion(),
        conversation.turnCount(),
        owner(conversation.owner()));
  }

  private static ChatbotOwnerResponse owner(Owner owner) {
    return new ChatbotOwnerResponse(owner.kind(), owner.id());
  }
}
