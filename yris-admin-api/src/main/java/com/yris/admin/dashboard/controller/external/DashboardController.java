package com.yris.admin.dashboard.controller.external;

import com.yris.admin.dashboard.dto.api.external.response.DashboardSummaryResponse;
import com.yris.admin.dashboard.dto.interdomain.result.DashboardSummaryResult;
import com.yris.admin.dashboard.service.DashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 요약 타일의 HTTP 경계.
 *
 * <p>경로가 자원 컬렉션이 아니라 <strong>화면 조립</strong>이다 — 네 수치는 어느 한 자원의 표현이 아니라 한 화면의 머리를 채우는 값 묶음이고, 그래서 복수
 * 명사 규약을 따르지 않는다.
 *
 * <p>타일별로 엔드포인트를 나누지 않는다. 넷이 늘 함께 그려지므로 나누면 타일끼리 다른 시점을 말할 수 있고, 그 어긋남을 화면이 되맞출 방법이 없다.
 */
@RestController
@RequestMapping("/v1/dashboard")
public class DashboardController {

  private final DashboardService dashboardService;

  public DashboardController(DashboardService dashboardService) {
    this.dashboardService = dashboardService;
  }

  /** 요약 타일 4수치. 등록 작품이 없어도 빈 응답이 아니라 값이 전부 0인 응답이다. */
  @GetMapping("/summary")
  public DashboardSummaryResponse summary() {
    DashboardSummaryResult result = dashboardService.summary();
    return new DashboardSummaryResponse(
        result.animeCount(),
        result.runningAnimeCount(),
        result.failedAnimeCount(),
        result.pendingReviewViewCount());
  }
}
