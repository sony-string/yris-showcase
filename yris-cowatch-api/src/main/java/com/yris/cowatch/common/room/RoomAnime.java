package com.yris.cowatch.common.room;

import com.yris.cowatch.common.catalog.AnimeTitle;

/**
 * 방 스냅샷의 작품.
 *
 * @param cowatchTitleId 방이 가리키는 같이보기 작품 — 작품이 지원 목록에서 빠져도 남는다
 * @param animeId 이은 우리 가이드 작품. 잇지 않았거나 작품이 지원 목록에서 빠졌으면 null
 * @param title TMDB 작품명 {@code {ko, en}} — 늘 객체로 싣고 빈 언어는 null 그대로
 * @param coverAssetUrl 목록용 포스터(16:9) CDN 절대 주소 — 로비 카드·순위 썸네일이 그린다. 없으면 null
 * @param bannerAssetUrl 메인 배너용 포스터(5:2) CDN 절대 주소 — 메인 큰 카드·캐러셀이 그린다. 배너가 없으면 목록용 주소, 둘 다 없으면 null
 */
public record RoomAnime(
    long cowatchTitleId,
    Long animeId,
    AnimeTitle title,
    String coverAssetUrl,
    String bannerAssetUrl) {}
