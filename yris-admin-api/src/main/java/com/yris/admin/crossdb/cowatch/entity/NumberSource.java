package com.yris.admin.crossdb.cowatch.entity;

/**
 * 같이보기 번호의 출처(SD-36). {@code TMDB}는 자동 번호를 따르고, {@code MANUAL}은 어드민이 고친 번호라 그룹 고르기·다시 받기가 덮지 않는다.
 * 직접 추가한 회차는 늘 {@code MANUAL}이다(SD-37).
 */
public enum NumberSource {
  TMDB,
  MANUAL
}
