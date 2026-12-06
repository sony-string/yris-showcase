package com.yris.admin.blocklayout.controller.external;

import com.yris.admin.blocklayout.dto.api.external.response.AdminEpisodeRowResponse;
import com.yris.admin.blocklayout.dto.interdomain.query.AdminEpisodeListQuery;
import com.yris.admin.blocklayout.dto.interdomain.result.AdminEpisodePageResult;
import com.yris.admin.blocklayout.service.BlockLayoutReadService;
import com.yris.admin.common.dto.PageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 어드민 회차 목록의 HTTP 경계 — 노출 설정 화면의 회차 선택기가 소비한다.
 *
 * <p><strong>파라미터를 문자열로, {@code required = false}로 받는다.</strong> 형식 위반을 프레임워크가 먼저 거절하면 응답이 오류 카탈로그의
 * 슬러그를 잃고, 부재를 거절하면 「생략 = 기본값」이라는 계약이 성립하지 않는다.
 *
 * <p>구성 조회와 다른 컨트롤러인 것은 리소스가 다르기 때문이다 — 이쪽은 회차 축을 목록으로 내리고, 노출 구성은 그 축 위의 서브리소스다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}/episodes")
public class AdminEpisodeListController {

  private final BlockLayoutReadService blockLayoutReadService;

  public AdminEpisodeListController(BlockLayoutReadService blockLayoutReadService) {
    this.blockLayoutReadService = blockLayoutReadService;
  }

  /**
   * 회차 목록 한 페이지 — 통산 번호 오름차순.
   *
   * @param animeId 회차를 셀 작품
   * @param page 1부터 세는 페이지 번호. 생략하면 첫 페이지다
   * @param size 한 페이지의 행 수. 생략하면 기본값이고 상한은 200이다
   * @param season 시즌 필터. 생략하면 전 시즌이다
   * @param startAbsolute 이동할 통산 회차 번호. 주어지면 {@code page}를 대신한다
   * @return 어드민 목록 공용 봉투. 페이지 번호는 <strong>1부터</strong> 센다
   */
  @GetMapping
  public PageResponse<AdminEpisodeRowResponse> list(
      @PathVariable long animeId,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size,
      @RequestParam(name = "season", required = false) String season,
      @RequestParam(name = "startAbsolute", required = false) String startAbsolute) {
    AdminEpisodePageResult result =
        blockLayoutReadService.listEpisodes(
            animeId, new AdminEpisodeListQuery(page, size, season, startAbsolute));
    return new PageResponse<>(
        result.items().stream().map(AdminEpisodeListController::toRow).toList(),
        result.page(),
        result.size(),
        result.totalCount());
  }

  private static AdminEpisodeRowResponse toRow(AdminEpisodePageResult.Row row) {
    return new AdminEpisodeRowResponse(
        row.episodeId(),
        row.absoluteNumber(),
        row.seasonNumber(),
        row.episodeNumber(),
        row.title(),
        row.overridden(),
        row.publishStatus());
  }
}
