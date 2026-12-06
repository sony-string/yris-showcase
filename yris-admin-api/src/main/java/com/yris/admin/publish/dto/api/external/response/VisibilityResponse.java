package com.yris.admin.publish.dto.api.external.response;

/**
 * 공개 축 한 벌.
 *
 * @param status 작품 축의 노출 상태
 * @param publishedViewCount 그 작품 <strong>전체</strong>의 게시 중 뷰 수 — 숨겨도 실제로 지워지지는 않는다(US-4.2)
 * @param listBadge 목록 강조 — {@code "new"}·{@code "update"}, 강조가 없으면 {@code null}. 키는 늘 실린다
 */
public record VisibilityResponse(String status, long publishedViewCount, String listBadge) {}
