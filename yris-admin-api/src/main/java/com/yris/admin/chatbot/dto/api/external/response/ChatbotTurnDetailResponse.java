package com.yris.admin.chatbot.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonRawValue;
import java.time.Instant;

/**
 * 턴 상세 — 목록 한 줄({@link ChatbotTurnRowResponse})의 칸에 아래를 더한다. 기록이 없는 칸은 {@code null}이다.
 *
 * @param evidence 저장된 JSON 배열 그대로 싣는다({@code @JsonRawValue}) — 화면이 문자열을 다시 파싱하지 않게
 * @param episodeCutBasis {@code view}·{@code progress}·{@code manual}
 * @param costUsdMicro 비용(정수 마이크로달러) — 단가 행이 없는 몫은 0
 * @param firstSentenceMs 접수부터 첫 문장까지. 이 기능 전의 턴은 {@code null}
 * @param durationMs 접수부터 답 완료까지. 이 기능 전의 턴·정상 완료가 아닌 턴은 {@code null}
 */
public record ChatbotTurnDetailResponse(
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
    String answer,
    @JsonRawValue String evidence,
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
