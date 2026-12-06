package com.yris.admin.chatbot.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 턴 목록 한 묶음 — 전체 개수는 없다(ARCH-FDH-356 §5).
 *
 * @param nextCursor 다음 묶음을 부를 커서(마지막 항목의 턴 id). 마지막 묶음이면 {@code null}
 */
public record ChatbotTurnPageResult(List<Turn> items, String nextCursor) {

  public ChatbotTurnPageResult {
    items = List.copyOf(items);
  }

  /**
   * 턴 한 줄 — 답과 근거는 없다(목록은 가볍게 둔다).
   *
   * @param animeTitle 표시 제목(한국어 → 영문 → 작품 번호)
   * @param episodeCut 답이 쓴 회차 상한
   * @param result 처리 결과. 진행 중이면 {@code null}
   * @param totalTokens prompt + completion + reasoning + embedding
   */
  public record Turn(
      long turnId,
      Instant createdAt,
      long animeId,
      String animeTitle,
      int episodeCut,
      String question,
      String result,
      Owner owner,
      String conversationId,
      long totalTokens) {}

  /**
   * 사용자 — 식별번호만 낸다(PRD NFR-3).
   *
   * @param kind {@code member}·{@code visitor}
   */
  public record Owner(String kind, String id) {}
}
