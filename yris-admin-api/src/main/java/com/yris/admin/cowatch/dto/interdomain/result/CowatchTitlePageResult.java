package com.yris.admin.cowatch.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 목록 한 페이지(ARCH §5.1). {@code totalCount}는 거른 뒤의 수다(§3.3).
 *
 * @param page 1부터
 */
public record CowatchTitlePageResult(List<Item> items, int page, int size, long totalCount) {

  public CowatchTitlePageResult {
    items = List.copyOf(items);
  }

  /**
   * 목록 항목 한 줄.
   *
   * @param kind {@code TV}·{@code MOVIE}(SD-32)
   * @param animeLink 이은 우리 작품과 이은 회차 수. 잇지 않았으면 null
   * @param lastError 목록에는 {@code at}이 없다(케이스 122)
   * @param netflixFoundBy 붙은 작품의 찾은 방법을 붙인 순으로 중복 없이
   * @param netflixTitleCount 지우지 않은 붙은 넷플릭스 작품 수 — 작품 조회 {@code netflixTitles} 길이와 같다
   * @param autoRefresh 정기 갱신 켜짐(SD-40)
   * @param linkCount 옛 칸 — 넷플릭스 링크 수
   * @param lastError 옛 칸 — TMDB 실패만
   * @param ottStatus 작품 조회와 같은 모양·산식 — 넷플릭스 → TVING → 쿠팡플레이
   */
  public record Item(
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
      List<CowatchTitleResult.OttStatus> ottStatus) {

    public Item {
      netflixFoundBy = List.copyOf(netflixFoundBy);
      ottStatus = List.copyOf(ottStatus);
    }
  }

  public record AnimeLink(long animeId, long linkedCount) {}

  public record LastError(String stage, String code, String message) {}
}
