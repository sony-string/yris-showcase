package com.yris.admin.chatbot.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 대화 목록 한 묶음 — 전체 개수는 없다(ARCH-FDH-356 §5).
 *
 * @param nextCursor {@code <last_turn_at의 유닉스 마이크로초>_<대화 UUID>}. 마지막 묶음이면 {@code null}
 */
public record ChatbotConversationPageResult(List<Conversation> items, String nextCursor) {

  public ChatbotConversationPageResult {
    items = List.copyOf(items);
  }

  /** 대화 한 줄 — 턴 수와 마지막 턴의 질문을 함께 낸다. */
  public record Conversation(
      String conversationId,
      String title,
      long animeId,
      String animeTitle,
      Instant createdAt,
      Instant lastTurnAt,
      String lastQuestion,
      long turnCount,
      ChatbotTurnPageResult.Owner owner) {}
}
