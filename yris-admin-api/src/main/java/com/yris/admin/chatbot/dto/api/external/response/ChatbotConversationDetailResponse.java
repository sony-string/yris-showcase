package com.yris.admin.chatbot.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 대화 상세 — 대화 목록 한 줄({@link ChatbotConversationRowResponse})의 칸에 토큰 합·비용 합과 턴 전부(턴 id 오름차순)를 더한다.
 *
 * @param totalTokens 턴 {@code totalTokens}의 합
 * @param costUsdMicro 턴 비용의 합
 */
public record ChatbotConversationDetailResponse(
    String conversationId,
    String title,
    long animeId,
    String animeTitle,
    Instant createdAt,
    Instant lastTurnAt,
    String lastQuestion,
    long turnCount,
    ChatbotOwnerResponse owner,
    long totalTokens,
    long costUsdMicro,
    List<Turn> turns) {

  /** 대화 안의 턴 한 줄 — 턴 목록 한 줄의 칸에 답을 더한다. */
  public record Turn(
      long turnId,
      Instant createdAt,
      long animeId,
      String animeTitle,
      int episodeCut,
      String question,
      String result,
      ChatbotOwnerResponse owner,
      String conversationId,
      long totalTokens,
      String answer) {}
}
