package com.yris.admin.chatbot.dto.api.external.response;

import java.time.Instant;

/** 대화 목록 한 줄 — 형태 정본은 SPEC-FDH-356-admin-api §3. */
public record ChatbotConversationRowResponse(
    String conversationId,
    String title,
    long animeId,
    String animeTitle,
    Instant createdAt,
    Instant lastTurnAt,
    String lastQuestion,
    long turnCount,
    ChatbotOwnerResponse owner) {}
