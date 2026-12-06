package com.yris.cowatch.tierlist.dto.interdomain.query;

import java.util.UUID;

/**
 * 티어표 목록 한 쪽.
 *
 * @param sort {@code recommended}·{@code newest}·{@code oldest} — 없거나 비면 추천순
 * @param q 검색어(검증 전) — 없으면 null
 * @param cursor 이전 쪽이 준 커서 — 첫 쪽이면 null
 * @param size 쪽 크기 — 없으면 null
 * @param ownerMemberId 내 티어표 목록의 회원 — 내 티어표가 아니거나 비회원이면 null
 * @param ownerVisitorId 내 티어표 목록의 방문자 번호 — 내 티어표가 아니거나 번호가 없으면 null
 */
public record TierBoardsQuery(
    String sort, String q, String cursor, Integer size, UUID ownerMemberId, UUID ownerVisitorId) {}
