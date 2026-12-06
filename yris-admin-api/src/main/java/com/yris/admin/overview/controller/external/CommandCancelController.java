package com.yris.admin.overview.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.overview.dto.api.external.request.CommandCancelRequest;
import com.yris.admin.overview.dto.interdomain.command.CancelReviewCommand;
import com.yris.admin.overview.service.AnimeOverviewService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 미소화 검수 명령 취소의 HTTP 경계.
 *
 * <p>경로가 명령 아래인 이유와 이름을 세션에서만 받는 이유는 잡 취소와 같다 — 대상이 식별자 하나로 정해지고, 감사에 남는 이름을 본문으로 받으면 누구든 남의 이름으로 쓸
 * 수 있다.
 *
 * <p>본문을 선택으로 받지 않는다. 사유가 필수라 본문 없는 요청은 이미 «사유를 안 적은 요청»이고, 그 판정을 service가 해야 카탈로그 슬러그가 응답에 실린다.
 */
@RestController
@RequestMapping("/v1/commands")
public class CommandCancelController {

  private final AnimeOverviewService animeOverviewService;

  public CommandCancelController(AnimeOverviewService animeOverviewService) {
    this.animeOverviewService = animeOverviewService;
  }

  /**
   * 명령을 회수한다 — 성공하면 <strong>빈 바디 200</strong>이다.
   *
   * <p>돌려줄 값이 없다. 취소는 스탬프를 찍는 일이고 화면은 곧바로 목록을 다시 받아 그 명령이 빠진 것을 확인한다.
   *
   * <p>이미 취소된 명령에 다시 취소를 걸어도 200이다(계약이 최초 스탬프를 유지한다).
   */
  @PostMapping("/{commandId}/cancel")
  public void cancel(
      @PathVariable String commandId,
      @RequestBody(required = false) CommandCancelRequest request,
      @AuthenticatedAdmin String actorName) {
    animeOverviewService.cancelReviewCommand(
        new CancelReviewCommand(commandId, request == null ? null : request.reason(), actorName));
  }
}
