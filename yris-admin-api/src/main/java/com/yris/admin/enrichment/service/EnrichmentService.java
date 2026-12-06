package com.yris.admin.enrichment.service;

import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.crossdb.guidegen.entity.EnrichmentQueueView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.EnrichmentDecisionRow;
import com.yris.admin.enrichment.dto.interdomain.command.CancelEnrichmentDecisionCommand;
import com.yris.admin.enrichment.dto.interdomain.command.EnrichmentDecisionCommand;
import com.yris.admin.enrichment.dto.interdomain.query.EnrichmentCandidateQuery;
import com.yris.admin.enrichment.dto.interdomain.result.EnrichmentCandidatePageResult;
import com.yris.admin.enrichment.exception.EnrichmentException;
import com.yris.admin.enrichment.service.EnrichmentContractGateway.CandidatePage;
import com.yris.admin.enrichment.service.EnrichmentContractGateway.Criteria;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 보강 후보 검수의 판정이 사는 자리 — 목록 조립 · 판정 적재 · 판정 회수 셋.
 *
 * <p><strong>좁히기·정렬·쪽 나누기는 전부 조회가 한다.</strong> 이 탭의 행은 구조 본문 전량과 하네스 지적 전량을 실어 형제 탭의 「전량 응답 + 화면이
 * 좁히기」를 쓸 수 없다 — 대기 후보 수의 상한이 실측되지 않은 상태에서 전량은 응답을 데이터 크기에 묶는다. 여기서 하는 계산은 받은 한 쪽 위의 판정 축 접기뿐이다.
 *
 * <p><strong>판정 축은 저장된 값이 아니다.</strong> 계약 뷰가 상태 열을 일부러 빼 놓아(모든 행이 같은 대기 상태) 「승격 요청함 · 반영 대기」는 후보
 * 행과 명령 표면을 맞춰 본 결과로만 선다. 그 두 조회가 한 시점에서 나온다는 것은 게이트웨이가 보증한다.
 *
 * <p><strong>재판정을 서버가 막는다.</strong> 화면이 반영 대기 카드의 판정 버튼을 죽이는 것은 한 어드민의 재클릭까지이고, 조회 뒤 상태가 바뀐 경우와 화면을
 * 우회한 호출은 여기서 막힌다. 그 방어가 있어야 「후보를 지목하는 취소」가 무엇을 거두는지 한 건으로 정해진다.
 *
 * <p>쓰기 둘의 트랜잭션 경계를 이 층이 연다 — 선판정 조회와 계약 호출이 한 경계 안에 있어야 판정과 호출이 같은 이야기를 한다. <strong>잠금을 걸지
 * 않는다</strong>: 판정과 호출 사이의 짧은 창은 계약의 거부와 소화의 상태 가드가 받는다.
 */
@Service
public class EnrichmentService {

  private final EnrichmentContractGateway contractGateway;

  public EnrichmentService(EnrichmentContractGateway contractGateway) {
    this.contractGateway = contractGateway;
  }

  /**
   * 대기 후보 한 쪽 — 좁히고 정렬하고 자른 뒤 행마다 판정 축을 접어 넣는다.
   *
   * <p>범위 밖 쪽은 거절이 아니라 빈 목록과 실제 전체 건수다.
   *
   * @throws EnrichmentException 파라미터 위반은 {@code invalid-query}, 계약 장애는 {@code upstream-unavailable}
   */
  public EnrichmentCandidatePageResult candidates(EnrichmentCandidateQuery query) {
    Integer episodeFrom =
        EnrichmentQueryValidator.episodeBoundary(query.episodeFrom(), "episodeFrom");
    Integer episodeTo = EnrichmentQueryValidator.episodeBoundary(query.episodeTo(), "episodeTo");
    EnrichmentQueryValidator.requireOrderedEpisodes(episodeFrom, episodeTo);
    String blockType = EnrichmentQueryValidator.blockType(query.blockType());
    FailedCondition failedCondition =
        EnrichmentQueryValidator.failedCondition(query.failedCondition());
    int page = EnrichmentQueryValidator.page(query.page());
    int size = EnrichmentQueryValidator.size(query.size());

    CandidatePage found =
        contractGateway.readCandidatePage(
            new Criteria(query.animeId(), episodeFrom, episodeTo, blockType, failedCondition),
            page,
            size);

    Map<String, String> axisByCandidate = axisByCandidate(found.openDecisions());
    return new EnrichmentCandidatePageResult(
        found.rows().stream().map(row -> toRow(row, axisByCandidate)).toList(),
        page,
        size,
        found.totalCount());
  }

  /**
   * 판정을 적재한다 — 승격·반려.
   *
   * <p>관문이 넷 겹친다: 판정값 어휘 · 반려의 사유 · 후보의 실존과 작품 일치 · 재판정. 앞의 둘은 계약을 부르기 전에 끝나고, 뒤의 둘은 계약 표면을 읽어
   * 판정한다.
   *
   * <p>적재는 <strong>집행이 아니다</strong>. 다음 증분 잡이 이 명령을 집어 가고, 그때도 후보가 사람 대기 상태일 때만 집행한다 — 그 상태 가드가 마지막
   * 방어선이다.
   *
   * @throws EnrichmentException 본문 위반은 {@code invalid-request}, 후보 부재는 {@code not-found}, 재판정은
   *     {@code decision-pending}, 계약 거부는 {@code contract-rejected}, 장애는 {@code
   *     upstream-unavailable}
   */
  @Transactional(transactionManager = "guideGenTransactionManager")
  public void decide(EnrichmentDecisionCommand command) {
    Decision decision = EnrichmentDecisionValidator.decision(command.decision());
    String reason = EnrichmentDecisionValidator.reason(decision, command.reason());

    requireWaitingCandidate(command.animeId(), command.candidateId());
    List<EnrichmentDecisionRow> pending =
        contractGateway.findDecisions(
            command.animeId(), command.candidateId(), AdminActivityView.STATE_OPEN);
    if (!pending.isEmpty()) {
      throw EnrichmentException.decisionPending(
          "candidate %s already has an open decision command".formatted(command.candidateId()));
    }

    contractGateway.enqueueDecision(command.candidateId(), decision, reason, command.actorName());
  }

  /**
   * 그 후보에 걸린 판정을 회수한다 — 갈래가 셋이다.
   *
   * <p>미소화 명령이 있으면 거두고, 없으면 <strong>최신 1건</strong>의 상태로 갈린다: 취소분({@link
   * AdminActivityView#STATE_CANCELED})은 「이 후보에 걸린 판정이 없다」가 이미 참이라 조용히 성공하고(200), 소화분은 늦었다는 사실을 알려야
   * 한다(409). 판정 명령이 하나도 없는 경우는 취소분과 같은 이유로 200이다. 계약이 상태를 하나 더하면 그 값도 409로 도착한다 — 조용한 성공보다 시끄러운 거절이
   * 안전한 자리다.
   *
   * <p>최신 1건으로 가르는 것이 안전한 이유는 계약이 소화분 뒤에 취소분이 오는 조합을 만들지 못하기 때문이다 — 취소는 미소화 명령에만 서고 소화분은 예외로 거부된다.
   *
   * <p><strong>실존 검사를 두지 않는다.</strong> 다른 작품의 후보를 지목하면 명령 조회가 그 작품 범위로 좁혀 있어 아무것도 잡히지 않고 멱등 갈래로 끝난다
   * — 남의 워크스페이스에 아무 것도 바꾸지 않고 아무 사실도 흘리지 않는다.
   *
   * @throws EnrichmentException 소화분이면 {@code command-consumed}, 계약 거부는 {@code contract-rejected},
   *     장애는 {@code upstream-unavailable}
   */
  @Transactional(transactionManager = "guideGenTransactionManager")
  public void cancelDecision(CancelEnrichmentDecisionCommand command) {
    String reason = EnrichmentDecisionValidator.cancelReason(command.reason());
    List<EnrichmentDecisionRow> commands =
        contractGateway.findDecisions(command.animeId(), command.candidateId(), null);

    Optional<EnrichmentDecisionRow> open =
        commands.stream()
            .filter(row -> AdminActivityView.STATE_OPEN.equals(row.getActivityState()))
            .findFirst();
    if (open.isPresent()) {
      contractGateway.cancelDecision(open.get().getCommandId(), reason, command.actorName());
      return;
    }
    if (commands.isEmpty()) {
      return;
    }
    String latestState = commands.getFirst().getActivityState();
    if (AdminActivityView.STATE_CANCELED.equals(latestState)) {
      return;
    }
    throw EnrichmentException.commandConsumed(
        "the latest decision command on candidate %s is %s, not open"
            .formatted(command.candidateId(), latestState));
  }

  /**
   * 그 작품의 대기 후보인가.
   *
   * <p>소화된 후보는 대기 모수를 벗어나 여기서 부재로 잡힌다 — 「같은 사실이 가이드에 두 번 들어가지 않는다」는 보증이 소화의 상태 가드보다
   * <strong>앞에서</strong> 선다.
   */
  private void requireWaitingCandidate(long animeId, UUID candidateId) {
    Optional<EnrichmentQueueView> candidate = contractGateway.findCandidate(animeId, candidateId);
    if (candidate.isEmpty()) {
      throw EnrichmentException.notFound(
          "candidate %s is not among the waiting candidates of anime %d"
              .formatted(candidateId, animeId));
    }
  }

  /**
   * 후보 식별자별 판정 축.
   *
   * <p>「후보당 미소화 판정 ≤ 1건」이 서 있어 둘이 설 수 없지만, 화면을 우회한 호출이 남긴 이력이 있어도 목록이 흔들리지 않도록 <strong>최신
   * 1건</strong>을 취한다. 조회가 최근 적재순이므로 먼저 온 것이 최신이다.
   */
  private static Map<String, String> axisByCandidate(List<EnrichmentDecisionRow> decisions) {
    Map<String, String> axis = new HashMap<>();
    for (EnrichmentDecisionRow decision : decisions) {
      axis.putIfAbsent(decision.getCandidateId(), Decision.axisOf(decision.getCommandType()));
    }
    return axis;
  }

  private static EnrichmentCandidatePageResult.Row toRow(
      EnrichmentQueueView view, Map<String, String> axisByCandidate) {
    String candidateId = view.getCandidateId().toString();
    return new EnrichmentCandidatePageResult.Row(
        candidateId,
        view.getEpisodeN(),
        view.getTargetLabel(),
        view.getBlockType(),
        view.getConfidenceScore(),
        view.getThresholdT(),
        view.getCandidateContent(),
        view.getCandidatePayload(),
        view.getCitationLines(),
        view.getEntityRefs(),
        view.isConditionLineCite(),
        view.isConditionConfidence(),
        view.isConditionNoForwardBleed(),
        view.isConditionHarness(),
        view.isConditionNoNewEntity(),
        view.getHarnessStopReason(),
        view.getHarnessFindings(),
        axisByCandidate.getOrDefault(candidateId, Decision.NONE));
  }
}
