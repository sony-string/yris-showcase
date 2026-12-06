package com.yris.admin.cowatch.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 목록 항목(ARCH §5.1).
 *
 * @param kind {@code TV}·{@code MOVIE}
 * @param animeLink 이은 우리 작품이 없으면 null
 * @param lastError 목록에는 {@code at}이 없다
 * @param netflixFoundBy 붙은 작품의 찾은 방법 — 붙인 순, 중복 없이
 * @param netflixTitleCount 지우지 않은 붙은 넷플릭스 작품 수
 * @param autoRefresh 정기 갱신 켜짐
 * @param linkCount 옛 칸 — 넷플릭스 링크 수
 * @param ottStatus 작품 조회와 같은 모양·산식 — 넷플릭스 → TVING → 쿠팡플레이
 */
public record CowatchTitleListItemResponse(
    long cowatchTitleId,
    long tmdbId,
    String kind,
    String titleKo,
    String titleEn,
    String status,
    boolean published,
    long episodeCount,
    long linkCount,
    long runtimeCount,
    AnimeLink animeLink,
    Instant lastCollectedAt,
    String lastCollectedBy,
    LastError lastError,
    List<String> netflixFoundBy,
    long netflixTitleCount,
    boolean autoRefresh,
    List<CowatchTitleResponse.OttStatus> ottStatus) {

  public record AnimeLink(long animeId, long linkedCount) {}

  public record LastError(String stage, String code, String message) {}
}
