package com.yris.cowatch.catalog.service;

import com.yris.cowatch.common.catalog.AnimeTitle;

/** 표의 작품명 두 칸을 계약의 작품명으로 바꾼다 — 목록과 상세가 같은 규칙을 쓴다. */
final class CatalogTitleNames {

  private CatalogTitleNames() {}

  /**
   * 값이 없거나 공백뿐인 언어는 null.
   *
   * <p>어드민이 저장 때 공백뿐인 이름을 NULL로 넣지만 읽는 쪽에서 한 번 더 막는다. 빈 문자열을 그대로 내보내면 클라이언트의 「다른 언어로 넘어가기」가 빈 이름을
   * 고른다.
   */
  static AnimeTitle of(String titleKo, String titleEn) {
    return new AnimeTitle(blankToNull(titleKo), blankToNull(titleEn));
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }
}
