package com.yris.admin.crossdb.cowatch.entity;

/** 저장 러닝타임의 출처. {@code MANUAL}은 TMDB 다시 받기가 덮지 않는다(FR-5). */
public enum RuntimeSource {
  TMDB,
  MANUAL
}
