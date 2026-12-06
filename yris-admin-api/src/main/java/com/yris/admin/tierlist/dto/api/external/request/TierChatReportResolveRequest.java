package com.yris.admin.tierlist.dto.api.external.request;

/**
 * 채팅 신고 처리 본문.
 *
 * @param messageId 메시지 UUID — service가 모양을 본다
 * @param action {@code DISMISS}·{@code CONFIRM}
 */
public record TierChatReportResolveRequest(String messageId, String action) {}
