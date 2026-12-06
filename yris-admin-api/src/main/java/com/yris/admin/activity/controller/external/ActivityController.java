package com.yris.admin.activity.controller.external;

import com.yris.admin.activity.dto.api.external.response.CommandActivityPageResponse;
import com.yris.admin.activity.dto.api.external.response.RevealActivityPageResponse;
import com.yris.admin.activity.dto.api.external.response.TransitionActivityPageResponse;
import com.yris.admin.activity.dto.interdomain.query.CommandActivityQuery;
import com.yris.admin.activity.dto.interdomain.query.RevealActivityQuery;
import com.yris.admin.activity.dto.interdomain.query.TransitionActivityQuery;
import com.yris.admin.activity.dto.interdomain.result.CommandActivityPageResult;
import com.yris.admin.activity.dto.interdomain.result.RevealActivityPageResult;
import com.yris.admin.activity.dto.interdomain.result.TransitionActivityPageResult;
import com.yris.admin.activity.service.ActivityService;
import com.yris.admin.activity.service.RevealActivityReader;
import com.yris.admin.common.dto.PageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「활동 기록」 탭의 HTTP 경계 — 명령 축·전이 축·공개 회차 변경 조회.
 *
 * <p><strong>쿼리 파라미터를 문자열로 받는다.</strong> 정수·시각으로 선언하면 «형식이 틀리다»를 프레임워크가 먼저 4xx로 처리하고, 그 응답의 {@code
 * detail}이 카탈로그의 사유 문면을 잃는다 — 검증은 service의 검증기가 지고 여기서는 손대지 않고 넘긴다. 같은 이유로 {@code required =
 * false}다: 부재를 프레임워크가 거절하면 «생략 = 기본값»이라는 계약이 성립하지 않는다.
 *
 * <p>경로의 작품 식별자만 정수로 받는다 — 비정수는 프레임워크의 400이고 슬러그는 {@code invalid-request}로 덮인다(전 컨트롤러 공통).
 *
 * <p>쓰기 표면이 없다(PRD FR-7). 명령 취소는 작품 개요 탭 소유다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}/activities")
public class ActivityController {

  private final ActivityService activityService;
  private final RevealActivityReader revealActivityReader;

  public ActivityController(
      ActivityService activityService, RevealActivityReader revealActivityReader) {
    this.activityService = activityService;
    this.revealActivityReader = revealActivityReader;
  }

  /**
   * 명령 기록 한 페이지 — 필터·정렬·페이징을 서버가 끝낸다.
   *
   * <p>범위를 넘는 페이지도 200이다. 화면은 함께 오는 전체 건수로 페이지 번호를 다시 그린다.
   */
  @GetMapping("/commands")
  public CommandActivityPageResponse commands(
      @PathVariable long animeId,
      @RequestParam(name = "group", required = false) String group,
      @RequestParam(name = "actor", required = false) String actor,
      @RequestParam(name = "from", required = false) String from,
      @RequestParam(name = "to", required = false) String to,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    CommandActivityPageResult result =
        activityService.commands(
            new CommandActivityQuery(animeId, group, actor, from, to, page, size));
    return new CommandActivityPageResponse(
        new PageResponse<>(
            result.items().stream().map(ActivityController::toRow).toList(),
            result.page(),
            result.size(),
            result.totalCount()),
        new CommandActivityPageResponse.Summary(
            result.summary().totalCount(),
            result.summary().openCount(),
            result.summary().canceledCount()));
  }

  /** 상태 전이 한 페이지 — 파라미터는 원문 그대로 service로 넘긴다. 해석·거절은 그쪽 몫이다. */
  @GetMapping("/transitions")
  public TransitionActivityPageResponse transitions(
      @PathVariable long animeId,
      @RequestParam(name = "group", required = false) String group,
      @RequestParam(name = "actor", required = false) String actor,
      @RequestParam(name = "from", required = false) String from,
      @RequestParam(name = "to", required = false) String to,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    TransitionActivityPageResult result =
        activityService.transitions(
            new TransitionActivityQuery(animeId, group, actor, from, to, page, size));
    return new TransitionActivityPageResponse(
        new PageResponse<>(
            result.items().stream().map(ActivityController::toRow).toList(),
            result.page(),
            result.size(),
            result.totalCount()),
        new TransitionActivityPageResponse.Summary(result.summary().totalCount()));
  }

  /** 공개 회차 변경 한 쪽 — 쪽 번호만 받고 크기는 고정이다. 범위를 넘는 쪽도 200이다. */
  @GetMapping("/reveals")
  public RevealActivityPageResponse reveals(
      @PathVariable long animeId, @RequestParam(name = "page", required = false) String page) {
    RevealActivityPageResult result =
        revealActivityReader.reveals(new RevealActivityQuery(animeId, page));
    return new RevealActivityPageResponse(
        new PageResponse<>(
            result.items().stream().map(ActivityController::toRow).toList(),
            result.page(),
            result.size(),
            result.totalCount()));
  }

  private static RevealActivityPageResponse.RevealActivityRow toRow(
      RevealActivityPageResult.Row row) {
    return new RevealActivityPageResponse.RevealActivityRow(
        row.changeId(),
        row.nameKey(),
        row.groupKey(),
        row.kind(),
        row.surface(),
        row.changeKind(),
        row.before(),
        row.after(),
        row.beforeBasis(),
        row.afterBasis(),
        row.addedSurfaces(),
        row.actor(),
        row.reason(),
        row.jobId(),
        row.createdAt());
  }

  private static TransitionActivityPageResponse.TransitionRow toRow(
      TransitionActivityPageResult.Row row) {
    return new TransitionActivityPageResponse.TransitionRow(
        row.transitionId(),
        row.animeId(),
        row.boundaryN(),
        row.lang(),
        row.blockType(),
        row.version(),
        row.fromStatus(),
        row.toStatus(),
        row.actor(),
        row.cause(),
        row.reason(),
        row.occurredAt());
  }

  private static CommandActivityPageResponse.CommandRow toRow(CommandActivityPageResult.Row row) {
    return new CommandActivityPageResponse.CommandRow(
        row.commandId().toString(),
        row.animeId(),
        row.commandType(),
        row.targetKey(),
        row.correction(),
        row.prior(),
        row.instruction(),
        row.reason(),
        row.actorName(),
        row.createdAt(),
        row.fulfilled(),
        row.fulfilledAt(),
        row.canceledAt(),
        row.canceledBy(),
        row.cancelReason(),
        row.activityState(),
        row.targetLabel());
  }
}
