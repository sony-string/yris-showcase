package com.yris.cowatch.tierlist.dto.interdomain.command;

import java.util.UUID;

/**
 * 댓글 신고.
 *
 * @param commentId 댓글
 * @param memberId 신고 회원 — 토큰이 없으면 null
 * @param visitorId 방문자 번호 — 없으면 null
 * @param reason 사유 코드(검증 끝)
 * @param reasonText 기타 사유 글(검증 전)
 */
public record ReportTierCommentCommand(
    long commentId, UUID memberId, UUID visitorId, String reason, String reasonText) {}
