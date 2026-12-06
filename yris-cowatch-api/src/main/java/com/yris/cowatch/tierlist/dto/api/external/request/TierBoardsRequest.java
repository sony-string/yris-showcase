package com.yris.cowatch.tierlist.dto.api.external.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

/**
 * 티어표 목록 조건 — 쿼리 파라미터를 묶는다.
 *
 * @param sort {@code recommended}·{@code newest}·{@code oldest} — 없거나 비면 추천순
 * @param q 검색어 — 길이는 서비스가 본다
 * @param cursor 이전 응답의 {@code nextCursor}
 * @param size 쪽 크기 — 없으면 20
 * @param mine 내 티어표만 — 없으면 전체
 */
public record TierBoardsRequest(
    @Pattern(regexp = "(recommended|newest|oldest)?") String sort,
    String q,
    String cursor,
    @Min(1) @Max(50) Integer size,
    Boolean mine) {}
