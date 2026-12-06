package com.yris.admin.chatbot.dto.api.external.response;

import java.time.Instant;

/**
 * 턴 목록 한 줄 — 형태 정본은 SPEC-FDH-356-admin-api §3. 답과 근거는 상세에만 있다.
 *
 * @param result 처리 결과. 진행 중({@code streaming})이면 {@code null}
 * @param totalTokens prompt + completion + reasoning + embedding
 */
public record ChatbotTurnRowResponse(
    long turnId,
    Instant createdAt,
    long animeId,
    String animeTitle,
    int episodeCut,
    String question,
    String result,
    ChatbotOwnerResponse owner,
    String conversationId,
    long totalTokens) {}
