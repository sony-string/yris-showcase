package com.yris.admin.chatbot.dto.api.external.response;

import java.util.List;

/** 턴 목록 한 묶음. {@code nextCursor}는 마지막 묶음이면 {@code null}이다. 전체 개수는 없다(ARCH-FDH-356 §5). */
public record ChatbotTurnPageResponse(List<ChatbotTurnRowResponse> items, String nextCursor) {}
