package com.yris.admin.review.service;

import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.EvidenceRow;
import com.yris.admin.crossdb.guidegen.repository.OnboardingRegistrationViewRepository;
import com.yris.admin.review.dto.interdomain.query.FactEvidenceQuery;
import com.yris.admin.review.dto.interdomain.result.FactEvidenceResult;
import com.yris.admin.review.exception.ReviewException;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 사실 하나의 근거 — 사실 목록에서 근거 패널을 열 때 읽는다.
 *
 * <p><strong>믿을 수 없는 인용 줄은 서버가 비운다.</strong> 원천이 바뀌었거나(위키 줄이 달라졌거나 줄거리 판정이 뒤집혔다) 기록 없이 추출 시점을 믿을 수
 * 없으면, 지금 원천의 같은 번호 줄은 그 사실의 근거가 아니다. 화면이 숨기게 맡기면 다른 화면이 그 줄을 근거로 보여 줄 수 있다. 추출 당시 판의 위키 링크는 그때도
 * 남긴다 — 사람이 그 판을 직접 열어 볼 수 있어야 한다. 줄거리 판이 바뀐 사실은 기록된 판의 문장을 그대로 싣는다(상태가 그 사실을 말한다).
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class FactEvidenceReader {

  /** 인용 줄을 비우는 근거 상태. */
  private static final Set<String> UNTRUSTED_STATES =
      Set.of("source_changed", "unrecorded_untrusted");

  /** 줄거리 판정 종류를 싣는 근거 종류 — 인용 줄 근거만 그 판정에 기댄다. */
  private static final Set<String> LINE_EVIDENCE_KINDS = Set.of("wiki_lines", "synopsis_sentences");

  private static final String EVIDENCE_ENRICHMENT = "enrichment";

  private final DeltaFactViewRepository deltaFactViewRepository;
  private final OnboardingRegistrationViewRepository onboardingRegistrationViewRepository;
  private final ObjectMapper objectMapper;

  public FactEvidenceReader(
      DeltaFactViewRepository deltaFactViewRepository,
      OnboardingRegistrationViewRepository onboardingRegistrationViewRepository,
      ObjectMapper objectMapper) {
    this.deltaFactViewRepository = deltaFactViewRepository;
    this.onboardingRegistrationViewRepository = onboardingRegistrationViewRepository;
    this.objectMapper = objectMapper;
  }

  /**
   * 근거.
   *
   * @throws ReviewException 파라미터 형식 위반 {@code invalid-query} · 사실이 없으면 {@code fact-not-found}
   */
  public FactEvidenceResult evidence(FactEvidenceQuery query) {
    long animeId = FactQueryParams.animeId(query.animeId());
    int episode = FactQueryParams.requiredPositive(query.episode(), "episode");
    String block = FactQueryParams.requiredText(query.block(), "block");
    String foldKey = FactQueryParams.requiredText(query.foldKey(), "foldKey");
    int ordinal = FactQueryParams.requiredPositive(query.ordinal(), "ordinal");

    List<EvidenceRow> rows =
        deltaFactViewRepository.findEvidence(animeId, episode, block, foldKey, ordinal);
    if (rows.isEmpty()) {
      throw ReviewException.factNotFound(
          "fact %d:%d:%s:%s#%d does not exist"
              .formatted(animeId, episode, block, foldKey, ordinal));
    }
    EvidenceRow row = rows.getFirst();
    boolean trusted = !UNTRUSTED_STATES.contains(row.getEvidenceState());
    return new FactEvidenceResult(
        episode,
        block,
        foldKey,
        ordinal,
        row.getEvidenceKind(),
        LINE_EVIDENCE_KINDS.contains(row.getEvidenceKind()) ? row.getPlotBasis() : null,
        row.getEvidenceState(),
        row.getPreCorrection(),
        trusted ? readJson(row.getLines()) : null,
        wiki(animeId, row),
        EVIDENCE_ENRICHMENT.equals(row.getEvidenceKind())
            ? new FactEvidenceResult.Enrichment(
                row.getCandidateContent(), readJson(row.getRefFacts()))
            : null);
  }

  /** 위키 주소 재료 — 페이지 제목이 있을 때만. 호스트가 비면 두 주소가 비고 재료는 남는다. */
  private FactEvidenceResult.Wiki wiki(long animeId, EvidenceRow row) {
    if (row.getWikiPageTitle() == null || row.getWikiPageTitle().isBlank()) {
      return null;
    }
    String host =
        WikiLinkAssembler.normalize(
            onboardingRegistrationViewRepository
                .findById(animeId)
                .map(OnboardingRegistrationView::getWikiEntrypoint)
                .orElse(null));
    return new FactEvidenceResult.Wiki(
        row.getWikiPageTitle(),
        row.getWikiRevisionRecorded(),
        row.getWikiRevisionCurrent(),
        WikiLinkAssembler.recordedUrl(host, row.getWikiRevisionRecorded()),
        WikiLinkAssembler.currentUrl(host, row.getWikiPageTitle()));
  }

  private JsonNode readJson(String json) {
    return json == null ? null : objectMapper.readTree(json);
  }
}
