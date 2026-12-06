package com.yris.admin.dashboard.service;

import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.dashboard.dto.interdomain.query.AnimeListQuery;
import com.yris.admin.dashboard.dto.interdomain.query.AnimeSearchQuery;
import com.yris.admin.dashboard.dto.interdomain.result.AnimeSearchResult;
import com.yris.admin.dashboard.dto.interdomain.result.AnimeWorkspacePageResult;
import com.yris.admin.dashboard.dto.interdomain.result.DashboardSummaryResult;
import com.yris.admin.dashboard.service.DashboardViewReader.SearchMatch;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 대시보드 조회 3종의 진입점 — <strong>검증하고, 읽고, 합친다</strong>.
 *
 * <p>세 조회가 서로를 부르지 않는다. 화면이 영역별로 실패를 격리하므로 한 영역의 조회가 다른 영역의 값을 필요로 하면 그 격리가 무너진다 — 요약 타일과 목록이 같은 검수
 * 대기 산식을 쓰는 것도 호출이 아니라 SQL 조각을 공유하는 방식이다.
 *
 * <p>검증을 여기서 하는 것은 슬러그를 지키기 위해서다. 파라미터 형식 위반을 프레임워크에 맡기면 응답의 오류 종류가 카탈로그 밖 값으로 덮여, 화면이 사유를 고를 수 없다.
 *
 * <p>트랜잭션 경계를 직접 열지 않는다. 이 서비스가 하는 일은 조율이고, 실제 읽기는 각자의 논리 DB 경계를 아는 두 reader가 연다.
 */
@Service
public class DashboardService {

  private final DashboardViewReader dashboardViewReader;
  private final AnimeExposureReader animeExposureReader;
  private final AssetUrlAssembler assetUrlAssembler;

  public DashboardService(
      DashboardViewReader dashboardViewReader,
      AnimeExposureReader animeExposureReader,
      AssetUrlAssembler assetUrlAssembler) {
    this.dashboardViewReader = dashboardViewReader;
    this.animeExposureReader = animeExposureReader;
    this.assetUrlAssembler = assetUrlAssembler;
  }

  /** 요약 타일 4수치. */
  public DashboardSummaryResult summary() {
    return dashboardViewReader.summary();
  }

  /**
   * 작품 목록 한 페이지.
   *
   * <p>범위를 넘는 페이지는 거절이 아니라 빈 목록이다 — 전체 건수가 요청마다 달라지는 값이라 «없는 페이지»가 형식 위반이 될 수 없고, 화면은 함께 오는 실제 전체
   * 건수로 페이지 번호를 다시 그린다.
   */
  public AnimeWorkspacePageResult listAnime(AnimeListQuery query) {
    int page = DashboardQueryValidator.page(query.page());
    int size = DashboardQueryValidator.size(query.size());
    return dashboardViewReader.findPage(page, size);
  }

  /**
   * 검색 제안 — 두 논리 DB의 값을 합쳐 한 줄을 만든다.
   *
   * <p>노출 여부와 커버를 <strong>이미 좁혀진 제안 목록</strong>에만 묻는다. 작품 전량을 먼저 읽고 거르면 상한과 무관하게 매번 전 작품을 훑게 된다.
   * 커버는 저장 키에 에셋 base를 붙인 완성 URL로 싣는다 — 큐레이션의 작품 추가가 고르는 순간 포스터를 그린다.
   *
   * <p>매치가 0건이면 두 번째 조회를 아예 하지 않는다 — 물어볼 대상이 없는 왕복이다.
   */
  public AnimeSearchResult search(AnimeSearchQuery query) {
    String text = DashboardQueryValidator.searchText(query.text());
    List<SearchMatch> matches = dashboardViewReader.search(text);
    Map<Long, AnimeExposureReader.Exposure> exposures =
        animeExposureReader.exposures(matches.stream().map(SearchMatch::animeId).toList());
    return new AnimeSearchResult(
        matches.stream()
            .map(
                match -> {
                  AnimeExposureReader.Exposure exposure = exposures.get(match.animeId());
                  return new AnimeSearchResult.Item(
                      match.animeId(),
                      match.displayTitle(),
                      exposure != null && exposure.opened(),
                      exposure == null
                          ? null
                          : assetUrlAssembler.absoluteOrNull(exposure.coverAssetKey()));
                })
            .toList());
  }
}
