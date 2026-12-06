package com.yris.core.anime.dto.api.external.response;

/**
 * 작품 카드 응답. required = {@code animeId}·{@code title} / nullable = {@code coverAssetUrl}·{@code
 * genreCode}·{@code totalEpisodes}·{@code recentView}·{@code hasViewableGuide}·{@code listBadge}.
 *
 * <p>매칭 축·등급·별칭·게시 상태 어느 것도 싣지 않는다 — 목록과 검색 결과의 스키마가 동일하다(ARCH LD-9). {@code recentView}는 가산
 * nullable이라 인증 상태도 스키마를 바꾸지 않는다(ARCH LD-4 · SPEC-FDH-27-entry).
 *
 * <p>{@code hasViewableGuide}는 3값이다 — {@code null}은 판정하지 못했다는 뜻이고 화면은 그 카드를 볼 수 있는 가이드가 있는 것으로
 * 다룬다(ARCH LD-12).
 *
 * <p>{@code listBadge}는 화면에 표시할 목록 강조다 — {@code "new" | "update" | null}이고 키는 항상 싣는다. 가이드 준비 중으로
 * 판정된 작품({@code hasViewableGuide == false})은 어드민이 강조를 켜 두었어도 {@code null}이다. 판정하지 못한 작품은 저장된 값을 그대로
 * 싣는다.
 */
public record AnimeCardResponse(
    long animeId,
    String title,
    String coverAssetUrl,
    String genreCode,
    Integer totalEpisodes,
    RecentViewResponse recentView,
    Boolean hasViewableGuide,
    String listBadge) {}
