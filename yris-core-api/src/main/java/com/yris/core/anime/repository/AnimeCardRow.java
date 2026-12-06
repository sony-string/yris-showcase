package com.yris.core.anime.repository;

/**
 * 작품 카드 한 행(요청 언어로 이미 해소된 상태).
 *
 * <p>커버는 <strong>키</strong>다 — 절대 URL 조립은 service가 {@code AssetUrlFactory}로 진다(D-42).
 *
 * <p>{@code title}이 {@code null}·공백일 수 있다 — 요청 언어 번역 결측은 매칭 경로에선 조용히 빠지지만 표시 경로에선 하드 실패(500)이고, 그
 * 판정은 service 몫이다.
 *
 * @param listBadge DB에 저장된 목록 강조({@code new|update}) 그대로다. 가이드 준비 중인 작품에서 지우는 일은 service 몫이다
 * @param searched 정규화한 검색어가 비지 않았는가 — 한 번의 조회에서 모든 행이 같은 값이다. 목록과 검색의 묶음 규칙을 service가 가르는 데 쓴다
 */
public record AnimeCardRow(
    long animeId,
    String title,
    String coverAssetKey,
    String genreCode,
    Integer totalEpisodes,
    String listBadge,
    boolean searched) {}
