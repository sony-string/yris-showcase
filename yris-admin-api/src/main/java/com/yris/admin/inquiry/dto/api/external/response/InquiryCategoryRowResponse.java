package com.yris.admin.inquiry.dto.api.external.response;

/** 카테고리 한 줄 — 목록 필터의 선택지. 숨긴 것도 실리고 그 사실을 값으로 알려 준다. */
public record InquiryCategoryRowResponse(
    String slug, String label, boolean hidden, Integer displayOrder) {}
