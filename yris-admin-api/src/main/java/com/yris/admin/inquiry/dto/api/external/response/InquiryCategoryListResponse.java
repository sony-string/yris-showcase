package com.yris.admin.inquiry.dto.api.external.response;

import java.util.List;

/** 카테고리 목록 — 표시 순서 그대로다. */
public record InquiryCategoryListResponse(List<InquiryCategoryRowResponse> items) {}
