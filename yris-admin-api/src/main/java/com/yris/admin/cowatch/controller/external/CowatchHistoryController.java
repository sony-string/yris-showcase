package com.yris.admin.cowatch.controller.external;

import com.yris.admin.common.dto.PageResponse;
import com.yris.admin.cowatch.dto.api.external.response.CowatchHistoryItemResponse;
import com.yris.admin.cowatch.dto.interdomain.query.CowatchHistoryQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchHistoryPageResult;
import com.yris.admin.cowatch.service.CowatchHistoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** #22 같이보기 변경 이력 — 최신순, 작품·한 일로 거른다(FR-10). */
@RestController
public class CowatchHistoryController {

  private final CowatchHistoryService cowatchHistoryService;

  public CowatchHistoryController(CowatchHistoryService cowatchHistoryService) {
    this.cowatchHistoryService = cowatchHistoryService;
  }

  @GetMapping("/v1/cowatch-titles/history")
  public PageResponse<CowatchHistoryItemResponse> history(
      @RequestParam(name = "titleId", required = false) String titleId,
      @RequestParam(name = "action", required = false) String action,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    CowatchHistoryPageResult result =
        cowatchHistoryService.page(new CowatchHistoryQuery(titleId, action, page, size));
    return new PageResponse<>(
        result.items().stream()
            .map(
                item ->
                    new CowatchHistoryItemResponse(
                        item.id(),
                        item.createdAt(),
                        item.actorName(),
                        item.action(),
                        item.cowatchTitleId(),
                        item.targetLabel(),
                        item.detailJson()))
            .toList(),
        result.page(),
        result.size(),
        result.totalCount());
  }
}
