package com.yris.core.curation.dto.api.external.response;

import java.util.List;

/**
 * 섹션별 카드 목록 응답.
 *
 * <p>{@code totalCount}·{@code hasMore}·{@code moreHref}를 두지 않는다 — 섹션당 카드는 어드민이 손으로 편성하는 한 줌이라
 * '나머지'도 총계도 존재하지 않는다.
 */
public record CurationSectionItemsResponse(List<CurationItemResponse> items) {}
