package com.yris.cowatch.tierlist.dto.interdomain.query;

import java.util.UUID;

/**
 * 답글 목록.
 *
 * @param commentId 최상위 댓글
 * @param memberId 요청 회원 — 토큰이 없으면 null
 * @param after 이 id보다 새 답글 — 처음부터면 null
 */
public record TierRepliesQuery(long commentId, UUID memberId, Long after) {}
