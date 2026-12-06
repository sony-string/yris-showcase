package com.yris.cowatch.chat.dto.api.external.response;

import java.util.List;

/**
 * 최근 대화 — 오래된 것부터, 최대 50개.
 *
 * @param messages 메시지 목록
 */
public record ChatMessagesResponse(List<ChatMessageResponse> messages) {}
