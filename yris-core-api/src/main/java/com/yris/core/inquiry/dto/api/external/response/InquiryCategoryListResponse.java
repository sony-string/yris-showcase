package com.yris.core.inquiry.dto.api.external.response;

import java.util.List;

/** 카테고리 목록 — 정렬이 계약이라 배열 순서가 곧 화면 순서다. */
public record InquiryCategoryListResponse(List<InquiryCategoryResponse> categories) {}
