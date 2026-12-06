package com.yris.admin.chatbot.dto.interdomain.result;

import java.util.List;

/**
 * 대화 상세 — 대화 한 줄과 그 대화의 턴 전부(턴 id 오름차순).
 *
 * @param totalTokens 턴 {@code totalTokens}의 합
 * @param costUsdMicro 턴 비용의 합
 */
public record ChatbotConversationDetailResult(
    ChatbotConversationPageResult.Conversation conversation,
    long totalTokens,
    long costUsdMicro,
    List<Turn> turns) {

  public ChatbotConversationDetailResult {
    turns = List.copyOf(turns);
  }

  /** 대화 안의 턴 한 줄 — 목록 한 줄에 답을 더한다. */
  public record Turn(ChatbotTurnPageResult.Turn turn, String answer) {}
}
