package com.yris.cowatch.tierlist.dto.interdomain.query;

import java.util.UUID;

/**
 * 티어표 스냅샷.
 *
 * @param boardId 티어표
 * @param memberId 요청 회원 — 비회원이면 null
 * @param visitorId 방문자 번호 — 없거나 형식이 틀리면 null
 */
public record TierBoardSnapshotQuery(String boardId, UUID memberId, UUID visitorId) {}
