package com.yris.admin.chatbot.dto.interdomain.result;

/**
 * 턴 상세 — 목록 한 줄에 답·근거·토큰 종류별 수·비용·응답 시간·추적 ID를 더한다. 기록이 없는 칸은 {@code null}이다.
 *
 * @param evidence 저장된 JSON 배열 원문
 * @param episodeCutBasis {@code view}·{@code progress}·{@code manual}
 * @param costUsdMicro 비용(마이크로달러) — 단가 행이 없는 몫은 0
 */
public record ChatbotTurnDetailResult(
    ChatbotTurnPageResult.Turn turn,
    String answer,
    String evidence,
    String episodeCutBasis,
    Tokens tokens,
    long costUsdMicro,
    Integer firstSentenceMs,
    Integer durationMs,
    String traceId,
    String model,
    String promptVersion) {

  /** 토큰 종류별 수. {@code cached}는 {@code prompt}의 일부다. */
  public record Tokens(int prompt, int cached, int completion, int reasoning, int embedding) {}
}
