package com.yris.cowatch.tierlist.dto.interdomain.query;

import java.util.UUID;

/**
 * 최상위 댓글 한 쪽 또는 새 댓글.
 *
 * @param boardId 티어표
 * @param memberId 요청 회원 — {@code mine} 판정, 토큰이 없으면 null
 * @param before 이 id보다 오래된 쪽 — 없으면 null
 * @param after 이 id보다 새 댓글 — 없으면 null
 * @param size 쪽 크기 — 없으면 null
 */
public record TierCommentsQuery(
    String boardId, UUID memberId, Long before, Long after, Integer size) {}
