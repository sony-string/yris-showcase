package com.yris.admin.publish.dto.api.external.response;

/**
 * 목록 강조 변경의 결과 — 저장된 값 하나.
 *
 * @param listBadge {@code "new"}·{@code "update"}, 강조가 꺼졌으면 {@code null}. 키는 늘 실린다
 */
public record ListBadgeResponse(String listBadge) {}
