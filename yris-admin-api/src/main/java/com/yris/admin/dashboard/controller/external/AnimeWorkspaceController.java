package com.yris.admin.dashboard.controller.external;

import com.yris.admin.common.dto.PageResponse;
import com.yris.admin.dashboard.dto.api.external.response.AnimeSearchResponse;
import com.yris.admin.dashboard.dto.api.external.response.AnimeWorkspaceRowResponse;
import com.yris.admin.dashboard.dto.interdomain.query.AnimeListQuery;
import com.yris.admin.dashboard.dto.interdomain.query.AnimeSearchQuery;
import com.yris.admin.dashboard.dto.interdomain.result.AnimeSearchResult;
import com.yris.admin.dashboard.dto.interdomain.result.AnimeWorkspacePageResult;
import com.yris.admin.dashboard.service.DashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 작품 목록·검색의 HTTP 경계.
 *
 * <p>경로가 단수 {@code anime}인 것은 그 낱말이 불가산 명사라서다 — 복수 명사 규약의 명시 예외이며, 식별자 이름을 단수로 못박은 용어집과 정합한다.
 *
 * <p><strong>파라미터를 문자열로 받는다.</strong> 정수로 선언하면 «정수가 아니다»를 프레임워크가 먼저 4xx로 처리하고, 그 응답의 오류 종류가 카탈로그
 * 슬러그가 아니라 일반 형식 오류로 덮인다 — 화면은 슬러그로 문구를 고르므로 그 순간 사유 표시가 사라진다. 같은 이유로 {@code required = false}다:
 * 부재를 프레임워크가 거절하면 «생략 = 기본값»이라는 계약이 성립하지 않는다.
 */
@RestController
@RequestMapping("/v1/anime")
public class AnimeWorkspaceController {

  private final DashboardService dashboardService;

  public AnimeWorkspaceController(DashboardService dashboardService) {
    this.dashboardService = dashboardService;
  }

  /**
   * 작품 목록 한 페이지 — 정렬과 페이징을 서버가 끝낸다.
   *
   * <p>범위를 넘는 페이지도 200이다. 화면은 함께 오는 전체 건수로 페이지 번호를 다시 그린다.
   */
  @GetMapping
  public PageResponse<AnimeWorkspaceRowResponse> list(
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    AnimeWorkspacePageResult result = dashboardService.listAnime(new AnimeListQuery(page, size));
    return new PageResponse<>(
        result.items().stream().map(AnimeWorkspaceController::toRow).toList(),
        result.page(),
        result.size(),
        result.totalCount());
  }

  /** 제목·식별자 자동완성. 매치가 없어도 200 빈 배열이다 — 화면이 그것으로 「검색 결과 없음」을 그린다. */
  @GetMapping("/search")
  public AnimeSearchResponse search(@RequestParam(name = "query", required = false) String query) {
    AnimeSearchResult result = dashboardService.search(new AnimeSearchQuery(query));
    return new AnimeSearchResponse(
        result.items().stream().map(AnimeWorkspaceController::toItem).toList());
  }

  private static AnimeWorkspaceRowResponse toRow(AnimeWorkspacePageResult.Row row) {
    return new AnimeWorkspaceRowResponse(
        row.animeId(),
        row.displayTitle(),
        row.latestJobStatus(),
        row.jobCount(),
        row.requestedRange() == null
            ? null
            : new AnimeWorkspaceRowResponse.EpisodeRange(
                row.requestedRange().start(), row.requestedRange().end()),
        row.pendingReviewViewCount(),
        row.withdrawn(),
        row.episodeSeasons().stream()
            .map(
                season ->
                    new AnimeWorkspaceRowResponse.EpisodeSeason(
                        season.season(),
                        season.registeredCount(),
                        season.generatedCount(),
                        season.publishedCount(),
                        season.hiddenCount()))
            .toList(),
        row.lastReview() == null
            ? null
            : new AnimeWorkspaceRowResponse.LastReview(
                row.lastReview().actorName(), row.lastReview().occurredAt()));
  }

  private static AnimeSearchResponse.Item toItem(AnimeSearchResult.Item item) {
    return new AnimeSearchResponse.Item(
        item.animeId(), item.displayTitle(), item.opened(), item.coverUrl());
  }
}
