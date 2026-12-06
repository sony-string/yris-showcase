package com.yris.admin.review.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.review.dto.api.external.request.ActiveVersionRequest;
import com.yris.admin.review.dto.api.external.request.PromoteViewsRequest;
import com.yris.admin.review.dto.api.external.response.ReviewViewDetailResponse;
import com.yris.admin.review.dto.api.external.response.ViewVersionDetailResponse;
import com.yris.admin.review.dto.api.external.response.ViewVersionListResponse;
import com.yris.admin.review.dto.interdomain.command.ConfirmQuarantineHoldCommand;
import com.yris.admin.review.dto.interdomain.command.PromoteViewsCommand;
import com.yris.admin.review.dto.interdomain.command.SelectActiveVersionCommand;
import com.yris.admin.review.dto.interdomain.query.ViewVersionQuery;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult;
import com.yris.admin.review.dto.interdomain.result.ViewVersionsResult;
import com.yris.admin.review.service.ReviewService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 뷰 하나를 다루는 HTTP 경계 — 상세·판 이력·판 본문 조회와 전이·검역 유지 확인·대표 판 지정.
 *
 * <p>뷰 키를 경로 변수 문자열로 받는다. 콜론 4튜플의 형태 판정은 service가 공용 파서로 하고, 위반은 조회 파라미터 위반 슬러그로 나간다.
 *
 * <p>행위자 이름은 <strong>세션에서만</strong> 온다({@code @AuthenticatedAdmin}). 바디로 받으면 누구든 남의 이름으로 계약의 감사 열을
 * 채운다.
 *
 * <p>검역 유지 확인은 본문을 읽지 않는다. 계약 함수가 사유를 받지 않으므로 {@code {}}든 본문 없음이든 같은 요청이고, 본문을 선언하지 않으면 프레임워크가 그것을
 * 거절할 이유도 없다.
 */
@RestController
@RequestMapping("/v1/views")
public class ReviewViewController {

  private final ReviewService reviewService;

  public ReviewViewController(ReviewService reviewService) {
    this.reviewService = reviewService;
  }

  /** 상세 — 판정 재료 전부와 카드 지목 동봉. */
  @GetMapping("/{viewKey}")
  public ReviewViewDetailResponse detail(@PathVariable String viewKey) {
    return toResponse(reviewService.detail(viewKey));
  }

  /** 판 이력 — 본문 없이, 최신 판부터. */
  @GetMapping("/{viewKey}/versions")
  public ViewVersionListResponse versions(@PathVariable String viewKey) {
    ViewVersionsResult result = reviewService.versions(viewKey);
    return new ViewVersionListResponse(
        result.items().stream()
            .map(
                item ->
                    new ViewVersionListResponse.Item(
                        item.version(),
                        item.active(),
                        item.status(),
                        item.createdAt(),
                        item.versionPublishedAt(),
                        item.adminEdited()))
            .toList());
  }

  /** 고른 판의 본문 — 판 번호는 검증 전 원문으로 받는다. */
  @GetMapping("/{viewKey}/versions/{version}")
  public ViewVersionDetailResponse version(
      @PathVariable String viewKey, @PathVariable String version) {
    return new ViewVersionDetailResponse(
        reviewService.version(new ViewVersionQuery(viewKey, version)).payload());
  }

  /**
   * 상태 전이 — 승인·일괄 승인·검역 해제·승인 취소. 성공은 <strong>빈 바디 200</strong>이고, 곧 요청 전량 전이다.
   *
   * <p>돌려줄 값이 없다. 화면은 곧바로 목록과 상세를 다시 받아 최신 자격 상태로 그린다.
   */
  @PostMapping("/promote")
  public void promote(
      @RequestBody PromoteViewsRequest request, @AuthenticatedAdmin String actorName) {
    reviewService.promote(
        new PromoteViewsCommand(
            request.viewKeys(), request.targetStatus(), request.reason(), actorName));
  }

  /** 검역 유지 확인 — 상태는 그대로, 확인자·시각만 남긴다. 재확인도 200이다. */
  @PostMapping("/{viewKey}/hold-quarantine")
  public void holdQuarantine(@PathVariable String viewKey, @AuthenticatedAdmin String actorName) {
    reviewService.confirmQuarantineHold(new ConfirmQuarantineHoldCommand(viewKey, actorName));
  }

  /** 대표 판 지정 — 직전 판 복귀도 같은 호출이다. 성공은 빈 바디 200이다. */
  @PostMapping("/{viewKey}/active-version")
  public void selectActiveVersion(
      @PathVariable String viewKey,
      @RequestBody ActiveVersionRequest request,
      @AuthenticatedAdmin String actorName) {
    reviewService.selectActiveVersion(
        new SelectActiveVersionCommand(viewKey, request.version(), actorName));
  }

  private static ReviewViewDetailResponse toResponse(ReviewViewDetailResult result) {
    return new ReviewViewDetailResponse(
        result.status(),
        result.payload(),
        result.payloadLen(),
        result.signals(),
        new ReviewViewDetailResponse.Reasons(
            toHarness(result.reasons().harness()),
            toForwardBleed(result.reasons().forwardBleed()),
            toIsolation(result.reasons().isolation())),
        toQuality(result.quality()),
        toQuality(result.sourceQuality()),
        result.sourceStatus(),
        toHallucination(result.hallucination()),
        result.maskTokenCount(),
        result.maskedSurfaces(),
        result.pendingCommandCount(),
        result.quarantineConfirmedBy(),
        result.quarantineConfirmedAt(),
        result.releasedBy(),
        result.releasedAt(),
        result.generatedTraceUrl(),
        result.cardTargets().stream()
            .map(
                card ->
                    new ReviewViewDetailResponse.CardTarget(
                        card.viewPath(),
                        card.editableFields(),
                        card.foldKey(),
                        card.factPath(),
                        card.episodeOrdinal(),
                        card.factCardCount(),
                        card.sourceEditable(),
                        card.removable(),
                        card.sources() == null
                            ? null
                            : card.sources().stream()
                                .map(
                                    source ->
                                        new ReviewViewDetailResponse.CardSource(
                                            source.foldKey(),
                                            source.episodeOrdinal(),
                                            source.factPath(),
                                            source.fields()))
                                .toList()))
            .toList(),
        result.adminEdited(),
        result.rebuildPending(),
        result.rebuildPendingAt(),
        result.rebuildPendingOrigin(),
        result.revisitView());
  }

  private static ReviewViewDetailResponse.HarnessReason toHarness(
      ReviewViewDetailResult.HarnessReason reason) {
    return reason == null
        ? null
        : new ReviewViewDetailResponse.HarnessReason(
            reason.code(), reason.roundsAttempted(), reason.repairAdopted());
  }

  private static ReviewViewDetailResponse.ForwardBleedReason toForwardBleed(
      ReviewViewDetailResult.ForwardBleedReason reason) {
    if (reason == null) {
      return null;
    }
    List<ReviewViewDetailResponse.EvidenceFact> facts =
        reason.evidenceFacts() == null
            ? null
            : reason.evidenceFacts().stream()
                .map(
                    fact ->
                        new ReviewViewDetailResponse.EvidenceFact(
                            fact.futureOrdinal(), fact.source(), fact.content()))
                .toList();
    return new ReviewViewDetailResponse.ForwardBleedReason(
        reason.evidence().stream()
            .map(
                anchor ->
                    new ReviewViewDetailResponse.Evidence(
                        anchor.line(), anchor.futureOrdinal(), anchor.evidenceValid()))
            .toList(),
        facts);
  }

  private static ReviewViewDetailResponse.IsolationReason toIsolation(
      ReviewViewDetailResult.IsolationReason reason) {
    return reason == null
        ? null
        : new ReviewViewDetailResponse.IsolationReason(
            reason.code(), reason.marker(), reason.errors());
  }

  private static ReviewViewDetailResponse.Quality toQuality(
      ReviewViewDetailResult.Quality quality) {
    if (quality == null) {
      return null;
    }
    List<ReviewViewDetailResponse.Finding> findings =
        quality.findings() == null
            ? null
            : quality.findings().stream()
                .map(
                    finding ->
                        new ReviewViewDetailResponse.Finding(
                            finding.criterion(),
                            finding.target(),
                            finding.reason(),
                            finding.repairNote()))
                .toList();
    return new ReviewViewDetailResponse.Quality(quality.decision(), quality.stopReason(), findings);
  }

  private static ReviewViewDetailResponse.Hallucination toHallucination(
      ReviewViewDetailResult.Hallucination hallucination) {
    return hallucination == null
        ? null
        : new ReviewViewDetailResponse.Hallucination(
            hallucination.reasonCode(), hallucination.count(), hallucination.claims());
  }
}
