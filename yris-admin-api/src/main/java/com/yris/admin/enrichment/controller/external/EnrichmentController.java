package com.yris.admin.enrichment.controller.external;

import com.yris.admin.common.dto.PageResponse;
import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.enrichment.dto.api.external.request.EnrichmentDecisionCancelRequest;
import com.yris.admin.enrichment.dto.api.external.request.EnrichmentDecisionRequest;
import com.yris.admin.enrichment.dto.api.external.response.EnrichmentCandidateResponse;
import com.yris.admin.enrichment.dto.interdomain.command.CancelEnrichmentDecisionCommand;
import com.yris.admin.enrichment.dto.interdomain.command.EnrichmentDecisionCommand;
import com.yris.admin.enrichment.dto.interdomain.query.EnrichmentCandidateQuery;
import com.yris.admin.enrichment.dto.interdomain.result.EnrichmentCandidatePageResult;
import com.yris.admin.enrichment.service.EnrichmentService;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「보강 후보」 탭의 HTTP 경계 — 조회 하나와 쓰기 둘.
 *
 * <p>경로를 이 탭의 자원 하나 아래로 모은다. 쓰기 둘이 지목하는 것은 언제나 <strong>후보</strong>이고 명령이 아니다 — 카드가 명령 번호를 모르는 채로
 * 판정과 회수를 걸 수 있어야 한다.
 *
 * <p><strong>쿼리 파라미터를 문자열로 받는다.</strong> 정수로 선언하면 「형식이 틀리다」를 프레임워크가 먼저 4xx로 처리하고, 그 응답의 {@code
 * detail}이 카탈로그의 사유 문면을 잃는다 — 검증은 service의 검증기가 지고 여기서는 손대지 않고 넘긴다. 같은 이유로 {@code required =
 * false}다: 부재를 프레임워크가 거절하면 「생략 = 기본값」이라는 계약이 성립하지 않는다.
 *
 * <p>경로 변수 둘만 타입으로 받는다 — 비정수 작품 번호와 형태가 깨진 후보 식별자는 프레임워크의 400이고 슬러그는 {@code invalid-request}로 덮인다(전
 * 컨트롤러 공통).
 *
 * <p><strong>행위자 이름은 세션에서만 온다.</strong> 본문으로 받으면 누구든 남의 이름으로 계약의 감사 열을 채운다. 인증 검사를 위해 이 탭이 따로 하는 일은
 * 없다 — 세션 인터셉터가 무인증 화이트리스트 밖의 모든 경로에 이미 걸려 있어, 경로를 신설하는 것만으로 목록 조회부터 401이다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}/enrichment-candidates")
public class EnrichmentController {

  private final EnrichmentService enrichmentService;

  public EnrichmentController(EnrichmentService enrichmentService) {
    this.enrichmentService = enrichmentService;
  }

  /**
   * 대기 후보 한 쪽 — 좁히기·정렬·쪽 나누기를 서버가 끝내고 행마다 판정 축을 붙인다.
   *
   * <p>범위를 넘는 쪽도 200이다. 화면은 함께 오는 전체 건수로 쪽 번호를 다시 그린다.
   */
  @GetMapping
  public PageResponse<EnrichmentCandidateResponse> candidates(
      @PathVariable long animeId,
      @RequestParam(name = "episodeFrom", required = false) String episodeFrom,
      @RequestParam(name = "episodeTo", required = false) String episodeTo,
      @RequestParam(name = "blockType", required = false) String blockType,
      @RequestParam(name = "failedCondition", required = false) String failedCondition,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    EnrichmentCandidatePageResult result =
        enrichmentService.candidates(
            new EnrichmentCandidateQuery(
                animeId, episodeFrom, episodeTo, blockType, failedCondition, page, size));
    return new PageResponse<>(
        result.items().stream().map(EnrichmentController::toResponse).toList(),
        result.page(),
        result.size(),
        result.totalCount());
  }

  /**
   * 판정을 적재한다 — 성공하면 <strong>빈 바디 200</strong>이다.
   *
   * <p>계약이 돌려준 명령 번호를 싣지 않는다. 화면이 곧바로 목록을 다시 읽어 축이 바뀐 것을 확인하므로 돌려줄 값이 없고, 반영 시점 안내 문구는 화면이 그린다.
   */
  @PostMapping("/{candidateId}/decisions")
  public void decide(
      @PathVariable long animeId,
      @PathVariable UUID candidateId,
      @RequestBody EnrichmentDecisionRequest request,
      @AuthenticatedAdmin String actorName) {
    enrichmentService.decide(
        new EnrichmentDecisionCommand(
            animeId, candidateId, request.decision(), request.reason(), actorName));
  }

  /**
   * 그 후보의 미소화 판정을 회수한다 — 성공하면 빈 바디 200이다.
   *
   * <p>본문 전체가 선택이다. 사유가 관문이 아니라 본문 없는 요청이 곧 「사유를 적지 않은 정상 회수」이고, 그것을 프레임워크가 거절하면 그 요청이 형식 위반으로 끝난다.
   *
   * <p>회수할 판정이 없어도 200이다 — 「이 후보에 걸린 판정이 없다」가 이미 참이기 때문이다.
   */
  @DeleteMapping("/{candidateId}/decision")
  public void cancelDecision(
      @PathVariable long animeId,
      @PathVariable UUID candidateId,
      @RequestBody(required = false) EnrichmentDecisionCancelRequest request,
      @AuthenticatedAdmin String actorName) {
    enrichmentService.cancelDecision(
        new CancelEnrichmentDecisionCommand(
            animeId, candidateId, request == null ? null : request.reason(), actorName));
  }

  private static EnrichmentCandidateResponse toResponse(EnrichmentCandidatePageResult.Row row) {
    return new EnrichmentCandidateResponse(
        row.candidateId(),
        row.episodeN(),
        row.targetLabel(),
        row.blockType(),
        row.confidenceScore(),
        row.thresholdT(),
        row.candidateContent(),
        row.candidatePayload(),
        row.citationLines(),
        row.entityRefs(),
        row.conditionLineCite(),
        row.conditionConfidence(),
        row.conditionNoForwardBleed(),
        row.conditionHarness(),
        row.conditionNoNewEntity(),
        row.harnessStopReason(),
        row.harnessFindings(),
        row.decision());
  }
}
