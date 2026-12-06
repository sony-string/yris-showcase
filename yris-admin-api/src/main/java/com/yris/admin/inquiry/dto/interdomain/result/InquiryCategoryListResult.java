package com.yris.admin.inquiry.dto.interdomain.result;

import java.util.List;

/** 문의 카테고리 전체 — 숨긴 것까지 표시 순서대로. 목록 필터의 선택지 원천이다. */
public record InquiryCategoryListResult(List<Category> items) {

  public InquiryCategoryListResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 카테고리 한 줄.
   *
   * @param label 한국어 라벨. 번역이 없으면 slug 가 대신 실린다
   */
  public record Category(String slug, String label, boolean hidden, Integer displayOrder) {}
}
