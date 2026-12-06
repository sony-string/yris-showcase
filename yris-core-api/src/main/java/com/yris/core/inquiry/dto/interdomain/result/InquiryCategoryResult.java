package com.yris.core.inquiry.dto.interdomain.result;

/** 카테고리 한 건 — 라벨·안내는 요청 언어로 해소된 값이다. */
public record InquiryCategoryResult(
    String slug, String label, String description, int displayOrder) {}
