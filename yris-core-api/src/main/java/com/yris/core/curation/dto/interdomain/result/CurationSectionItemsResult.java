package com.yris.core.curation.dto.interdomain.result;

import java.util.List;

/**
 * 한 섹션의 카드 목록.
 *
 * <p>빈 배열은 정상 응답이다 — 섹션의 존재 여부와 카드 유무는 다른 축이다.
 *
 * @param items 서버가 {@code display_order} 오름차순으로 정렬해 내린 카드
 */
public record CurationSectionItemsResult(List<CurationItemResult> items) {}
