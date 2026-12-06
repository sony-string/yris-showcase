package com.yris.core.anime.dto.interdomain.result;

/**
 * 작품 카드 — 표시 제목이 해소되고 커버가 절대 URL로 조립된 상태.
 *
 * <p>매칭 축·등급·별칭 값 어느 것도 싣지 않는다 — 목록과 검색 결과의 계약이 동일하다(ARCH LD-9).
 *
 * @param genreCode {@code null} 허용 — 결측이면 FE가 그 필드만 생략한다
 * @param totalEpisodes {@code null} 허용 — 위와 같다
 * @param recentView {@code null} 허용 — 익명·이력 없음. 가산 nullable이라 인증 상태가 스키마를 바꾸지 않는다(ARCH LD-4)
 * @param hasViewableGuide 볼 수 있는 가이드가 하나라도 있는가. {@code null}은 <b>판정하지 못함</b>이지 「없음」이 아니다(ARCH
 *     LD-12)
 * @param listBadge 화면에 표시할 목록 강조({@code new|update}). {@code null}은 강조가 없거나, 있어도 가이드 준비 중으로 판정된
 *     작품이다
 */
public record AnimeCardResult(
    long animeId,
    String title,
    String coverAssetUrl,
    String genreCode,
    Integer totalEpisodes,
    RecentViewResult recentView,
    Boolean hasViewableGuide,
    String listBadge) {}
