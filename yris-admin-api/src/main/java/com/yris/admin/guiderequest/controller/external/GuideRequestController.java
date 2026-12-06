package com.yris.admin.guiderequest.controller.external;

import com.yris.admin.guiderequest.dto.api.external.response.GuideRequestListResponse;
import com.yris.admin.guiderequest.dto.api.external.response.GuideRequestRowResponse;
import com.yris.admin.guiderequest.dto.interdomain.query.GuideRequestListQuery;
import com.yris.admin.guiderequest.dto.interdomain.result.GuideRequestItemResult;
import com.yris.admin.guiderequest.service.GuideRequestService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 가이드 요청 탭의 HTTP 경계 — 작품별 요청 수 목록 하나다.
 *
 * <p>쿼리 파라미터를 문자열로 받는다. 열거형으로 선언하면 어휘 밖 값을 프레임워크가 먼저 거절해 카탈로그 슬러그를 잃는다.
 */
@RestController
@RequestMapping("/v1/guide-requests")
public class GuideRequestController {

  private final GuideRequestService guideRequestService;

  public GuideRequestController(GuideRequestService guideRequestService) {
    this.guideRequestService = guideRequestService;
  }

  @GetMapping
  public GuideRequestListResponse list(
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "sort", required = false) String sort) {
    return new GuideRequestListResponse(
        guideRequestService.list(new GuideRequestListQuery(status, sort)).items().stream()
            .map(GuideRequestController::toRow)
            .toList());
  }

  private static GuideRequestRowResponse toRow(GuideRequestItemResult item) {
    return new GuideRequestRowResponse(
        item.animeId(),
        item.titleKo(),
        item.coverAssetUrl(),
        item.guideStatus(),
        item.totalCount(),
        item.memberCount(),
        item.visitorCount(),
        item.lastRequestedAt());
  }
}
