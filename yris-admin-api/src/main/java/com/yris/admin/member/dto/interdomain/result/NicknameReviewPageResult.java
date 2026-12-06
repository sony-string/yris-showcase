package com.yris.admin.member.dto.interdomain.result;

import java.util.List;

/**
 * 닉네임 검토 목록 한 페이지 — 범위 밖 페이지는 빈 목록과 실제 전체 건수다.
 *
 * @param page 1부터 세는 현재 페이지
 * @param size 한 페이지 크기
 * @param totalCount 조건에 맞는 전체 건수
 */
public record NicknameReviewPageResult(
    List<NicknameReviewRowResult> items, int page, int size, long totalCount) {

  public NicknameReviewPageResult {
    items = List.copyOf(items);
  }
}
