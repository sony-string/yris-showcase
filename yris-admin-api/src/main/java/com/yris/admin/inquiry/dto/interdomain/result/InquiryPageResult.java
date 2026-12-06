package com.yris.admin.inquiry.dto.interdomain.result;

import java.util.List;

/**
 * 문의 목록 한 페이지.
 *
 * @param totalCount 필터 결과 전체 건수 — 화면의 번호 페이지네이션이 이 값으로 선다
 */
public record InquiryPageResult(
    List<InquiryItemResult> items, int page, int size, long totalCount) {

  public InquiryPageResult {
    items = items == null ? List.of() : List.copyOf(items);
  }
}
