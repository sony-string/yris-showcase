package com.yris.core.curation.repository;

/**
 * 섹션 카드 한 행(요청 언어로 이미 해소된 상태).
 *
 * <p>드라이빙 테이블이 {@code curation_section}이고 아래 조인이 전부 LEFT라, <strong>{@code animeId}가 {@code null}인
 * 행</strong>이 정상적으로 나온다 — 편성이 0건이거나 편성된 작품이 전부 비공개인 경우다. 그 행은 "섹션이 존재한다"는 사실만 나르는 자리표시자이고 카드가 아니다.
 *
 * <p>커버는 <strong>키</strong>다. 절대 URL 조립은 service가 진다.
 */
public interface CurationItemRow {

  /** {@code null}이면 카드가 아니라 섹션 존재만 알리는 행이다(비공개 작품 또는 편성 0건). */
  Long getAnimeId();

  String getTitle();

  String getCoverAssetKey();

  String getGenreCode();

  Integer getTotalEpisodes();

  String getRecommendationReason();
}
