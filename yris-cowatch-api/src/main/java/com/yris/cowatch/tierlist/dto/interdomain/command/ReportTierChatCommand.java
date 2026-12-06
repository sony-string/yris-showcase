package com.yris.cowatch.tierlist.dto.interdomain.command;

import java.util.UUID;

/**
 * 채팅 메시지 신고.
 *
 * @param boardId 티어표
 * @param messageId 메시지
 * @param memberId 신고 회원 — 토큰이 없으면 null
 * @param visitorId 방문자 번호 — 없으면 null
 * @param reason 사유 코드(검증 끝)
 * @param reasonText 기타 사유 글(검증 전)
 */
public record ReportTierChatCommand(
    String boardId,
    String messageId,
    UUID memberId,
    UUID visitorId,
    String reason,
    String reasonText) {}
