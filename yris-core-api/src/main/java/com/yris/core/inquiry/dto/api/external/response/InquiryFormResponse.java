package com.yris.core.inquiry.dto.api.external.response;

import java.util.List;

/** 폼 정의 — 어떤 카테고리의 무슨 입력을 그릴지. 배열 순서가 화면 순서다. */
public record InquiryFormResponse(String slug, List<InquiryFormFieldResponse> fields) {}
