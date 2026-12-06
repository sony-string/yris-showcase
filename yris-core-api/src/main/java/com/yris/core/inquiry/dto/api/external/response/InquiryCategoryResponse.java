package com.yris.core.inquiry.dto.api.external.response;

/**
 * 카테고리 목록의 한 항목.
 *
 * <p>개방 여부를 싣지 않는다 — 모든 창구가 두 경로에 다 열려 있어 가릴 것이 없다.
 *
 * @param description 미저작이면 {@code null}
 */
public record InquiryCategoryResponse(
    String slug, String label, String description, int displayOrder) {}
