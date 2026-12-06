package com.yris.core.anime.dto.api.external.response;

import java.util.List;

/**
 * 목록·검색 공용 응답 — 전량 반환이라 {@code totalCount}·{@code hasMore}를 싣지 않는다(ARCH LD-3).
 *
 * <p>배열 순서가 곧 화면 순서다. 순서는 서버가 정한다 — 화면은 다시 정렬하지 않는다.
 */
public record AnimeListResponse(List<AnimeCardResponse> items) {}
