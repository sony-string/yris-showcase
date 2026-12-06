package com.yris.admin.review.controller.external;

import com.yris.admin.review.dto.api.external.response.FactEvidenceResponse;
import com.yris.admin.review.dto.api.external.response.FactListResponse;
import com.yris.admin.review.dto.api.external.response.FactUsageResponse;
import com.yris.admin.review.dto.api.external.response.RebuildPendingResponse;
import com.yris.admin.review.dto.interdomain.query.FactEvidenceQuery;
import com.yris.admin.review.dto.interdomain.query.FactListQuery;
import com.yris.admin.review.dto.interdomain.query.FactUsageQuery;
import com.yris.admin.review.dto.interdomain.result.FactEvidenceResult;
import com.yris.admin.review.dto.interdomain.result.FactListResult;
import com.yris.admin.review.dto.interdomain.result.FactUsageResult;
import com.yris.admin.review.dto.interdomain.result.RebuildPendingResult;
import com.yris.admin.review.service.FactEvidenceReader;
import com.yris.admin.review.service.FactListReader;
import com.yris.admin.review.service.FactUsageReader;
import com.yris.admin.review.service.RebuildPendingReader;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 원천 사실 목록 조회의 HTTP 경계 — 목록·사용처·근거·다시 만들어질 뷰 수.
 *
 * <p>질의 파라미터를 문자열로, {@code required = false}로 받는다 — 근거는 검수 목록 경계와 같다(형식 위반이 오류 카탈로그의 슬러그를 잃지 않게).
 * 대상 고르기만 반복 파라미터라 문자열 목록으로 받는다 — 문자열 하나로 받으면 반복 값이 쉼표로 이어 붙어 오는데 접기 키에 쉼표가 들 수 있다.
 */
@RestController
@RequestMapping("/v1/anime")
public class FactListController {

  private final FactListReader factListReader;
  private final FactUsageReader factUsageReader;
  private final FactEvidenceReader factEvidenceReader;
  private final RebuildPendingReader rebuildPendingReader;

  public FactListController(
      FactListReader factListReader,
      FactUsageReader factUsageReader,
      FactEvidenceReader factEvidenceReader,
      RebuildPendingReader rebuildPendingReader) {
    this.factListReader = factListReader;
    this.factUsageReader = factUsageReader;
    this.factEvidenceReader = factEvidenceReader;
    this.rebuildPendingReader = rebuildPendingReader;
  }

  /** 사실 목록 한 쪽. */
  @GetMapping("/{animeId}/facts")
  public FactListResponse facts(
      @PathVariable long animeId,
      @RequestParam(name = "episode", required = false) String episode,
      @RequestParam(name = "block", required = false) String block,
      @RequestParam(name = "subject", required = false) List<String> subject,
      @RequestParam(name = "risk", required = false) String risk,
      @RequestParam(name = "cursor", required = false) String cursor,
      @RequestParam(name = "size", required = false) String size) {
    FactListResult result =
        factListReader.list(
            new FactListQuery(animeId, episode, block, subject, risk, cursor, size));
    return new FactListResponse(
        result.subjects().stream().map(FactListController::toSubject).toList(),
        result.entityNames().entrySet().stream()
            .collect(
                Collectors.toMap(
                    Map.Entry::getKey,
                    entry ->
                        new FactListResponse.EntityName(
                            entry.getValue().en(), entry.getValue().ko()))),
        result.requiredBlockFacts().entrySet().stream()
            .collect(
                Collectors.toMap(
                    Map.Entry::getKey,
                    entry ->
                        new FactListResponse.RequiredBlockCount(
                            entry.getValue().active(), entry.getValue().pendingRemoval()))),
        new FactListResponse.Summary(
            result.summary().pendingSourceCommandCount(),
            result.summary().failedSourceCommandCount(),
            result.summary().readOnlyHiddenCount()),
        result.nextCursor());
  }

  /** 사실 하나의 사용처 전량. */
  @GetMapping("/{animeId}/facts/usage")
  public FactUsageResponse usage(
      @PathVariable long animeId,
      @RequestParam(name = "episode", required = false) String episode,
      @RequestParam(name = "block", required = false) String block,
      @RequestParam(name = "foldKey", required = false) String foldKey) {
    FactUsageResult result =
        factUsageReader.usage(new FactUsageQuery(animeId, episode, block, foldKey));
    return new FactUsageResponse(
        result.items().stream()
            .map(
                item ->
                    new FactUsageResponse.Item(
                        item.viewKey(),
                        item.boundary(),
                        item.lang(),
                        item.blockType(),
                        item.status(),
                        item.adminEdited(),
                        item.useKinds(),
                        item.factPaths()))
            .toList(),
        result.unknownViews().stream()
            .map(view -> new FactUsageResponse.UnknownView(view.viewKey(), view.status()))
            .toList());
  }

  /** 사실 하나의 근거. */
  @GetMapping("/{animeId}/facts/evidence")
  public FactEvidenceResponse evidence(
      @PathVariable long animeId,
      @RequestParam(name = "episode", required = false) String episode,
      @RequestParam(name = "block", required = false) String block,
      @RequestParam(name = "foldKey", required = false) String foldKey,
      @RequestParam(name = "ordinal", required = false) String ordinal) {
    FactEvidenceResult result =
        factEvidenceReader.evidence(
            new FactEvidenceQuery(animeId, episode, block, foldKey, ordinal));
    return new FactEvidenceResponse(
        result.episode(),
        result.block(),
        result.foldKey(),
        result.ordinal(),
        result.evidenceKind(),
        result.plotBasis(),
        result.state(),
        result.preCorrection(),
        result.lines(),
        result.wiki() == null
            ? null
            : new FactEvidenceResponse.Wiki(
                result.wiki().pageTitle(),
                result.wiki().revisionRecorded(),
                result.wiki().revisionCurrent(),
                result.wiki().recordedUrl(),
                result.wiki().currentUrl()),
        result.enrichment() == null
            ? null
            : new FactEvidenceResponse.Enrichment(
                result.enrichment().candidateContent(), result.enrichment().refFacts()));
  }

  /** 다음 증분 잡에서 다시 만들어질 뷰 수. */
  @GetMapping("/{animeId}/rebuild-pending")
  public RebuildPendingResponse rebuildPending(@PathVariable long animeId) {
    RebuildPendingResult result = rebuildPendingReader.count(animeId);
    return new RebuildPendingResponse(
        result.total(),
        result.approved(),
        result.published(),
        result.hidden(),
        result.other(),
        result.adminEdited(),
        result.latestRecordedAt());
  }

  private static FactListResponse.Subject toSubject(FactListResult.Subject subject) {
    return new FactListResponse.Subject(
        subject.block(),
        subject.subjectKey(),
        subject.labelEn(),
        subject.labelKo(),
        subject.foldKeys(),
        subject.hasRisk(),
        subject.firstEpisode(),
        subject.facts().stream().map(FactListController::toFact).toList());
  }

  private static FactListResponse.Fact toFact(FactListResult.Fact fact) {
    return new FactListResponse.Fact(
        fact.episode(),
        fact.foldKey(),
        fact.ordinal(),
        fact.sameKeyCount(),
        fact.kind(),
        fact.lane(),
        fact.fillerArcId(),
        fact.payload(),
        fact.itemDigests(),
        new FactListResponse.Origin(
            fact.origin().kind(), fact.origin().version(), fact.origin().extractedAt()),
        new FactListResponse.Risk(
            fact.risk().state(),
            fact.risk().forwardBleed(),
            fact.risk().hallucination(),
            fact.risk().hallucinationClaims()),
        fact.editable(),
        new FactListResponse.Removable(
            fact.removable().item(), fact.removable().fact(), fact.removable().subject()),
        fact.nonRemovableItemPaths(),
        new FactListResponse.Usage(
            fact.usage().viewCount(),
            fact.usage().firstBoundary(),
            fact.usage().useKinds(),
            fact.usage().unknownViewCount()),
        fact.pendingCommands().stream()
            .map(
                command ->
                    new FactListResponse.PendingCommand(
                        command.commandId().toString(),
                        command.scope(),
                        command.action(),
                        command.factPath(),
                        command.correctedFields(),
                        command.actorName(),
                        command.createdAt(),
                        command.digestFailure() == null
                            ? null
                            : new FactListResponse.DigestFailure(
                                command.digestFailure().kind(),
                                command.digestFailure().failedAt())))
            .toList());
  }
}
