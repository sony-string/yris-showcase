package com.yris.admin.chatbot.dto.api.external.response;

import java.util.List;

/**
 * 대화 목록 한 묶음. {@code nextCursor}는 {@code <last_turn_at의 유닉스 마이크로초>_<대화 UUID>}이고 마지막 묶음이면 {@code
 * null}이다.
 */
public record ChatbotConversationPageResponse(
    List<ChatbotConversationRowResponse> items, String nextCursor) {}
