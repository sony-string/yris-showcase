package com.yris.admin.review.service;

import com.yris.admin.crossdb.guidegen.entity.ReviewCardTargetView;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository.ReviewDetailRow;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.CardSource;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.CardTarget;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.Evidence;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.EvidenceFact;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.Finding;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.ForwardBleedReason;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.Hallucination;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.HarnessReason;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.IsolationReason;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.Quality;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.Reasons;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * 계약 열을 상세 응답 필드로 옮기는 <strong>번역기</strong> — 값을 가공하지 않고 결손만 규칙대로 채운다.
 *
 * <p>규칙은 셋으로 갈린다. 사유 3축(하네스·누출·격리)은 사유 코드가 비면 <strong>키 자체가 없다</strong> — 화면이 «사유 없음»과 «결손»을 같은 자리로
 * 그리지 않는다. 그 밖의 자리(품질·원어·자문·해제 이력·확인 스탬프)는 키를 두고 값만 {@code null}이다. 사유 축 안쪽 목록(누출 앵커·자문 발췌)은 결손이면 빈
 * 목록이다 — 화면이 목록을 돌리는 자리라 {@code null}이 오면 그리는 코드가 깨진다.
 *
 * <p><strong>품질 지적 목록의 {@code null}은 지키고 빈 배열로 바꾸지 않는다.</strong> 계약에서 {@code null}은 «채점 기록 자체가
 * 없음»이고 {@code []}는 «채점했는데 지적 없음»이다 — 둘을 합치면 무판정이 합격으로 읽힌다.
 *
 * <p>원천 JSONB의 키가 계약 정본과 어긋난 구형 판(발췌 없는 자문·본문 없는 사유 행)에도 예외를 내지 않는다 — 결손 규칙으로 채우고 화면이 문구로 드러낸다.
 */
@Service
public class ReviewDetailTranslator {

  private static final String SIGNAL_FORWARD_BLEED = "forwardBleed";
  private static final String SIGNAL_HARNESS = "harness";
  private static final String SIGNAL_ENRICHED_AUTO = "enrichedAuto";
  private static final String SIGNAL_NAME_AUTO = "nameAuto";
  private static final String SIGNAL_MASKING_FALLBACK = "maskingFallback";
  private static final String SIGNAL_ISOLATION = "isolation";

  private final ObjectMapper objectMapper;

  public ReviewDetailTranslator(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /**
   * 상세 한 벌.
   *
   * @param row 계약 뷰 한 줄 — JSONB 자리는 원문 문자열이다
   * @param cards 그 뷰의 카드 지목 전량
   * @param traceUrl 서버가 조립한 관측 주소. 없으면 {@code null}
   * @param rebuildMarks 다시 만들어질 까닭과 다시 볼 뷰 여부 — 상세 행과 다른 표면에서 읽는다
   */
  public ReviewViewDetailResult translate(
      ReviewDetailRow row,
      List<ReviewCardTargetView> cards,
      String traceUrl,
      RebuildMarks rebuildMarks) {
    return new ReviewViewDetailResult(
        row.getStatus(),
        readJson(row.getPayload()),
        row.getPayloadLen(),
        signals(row),
        new Reasons(harness(row), forwardBleed(row), isolation(row)),
        quality(row.getQualityDecision(), row.getQualityStopReason(), row.getQualityFindings()),
        sourceQuality(row),
        row.getSourceStatus(),
        hallucination(row),
        row.getMaskTokenCount(),
        strings(node(row.getMaskedSurfaces())),
        row.getPendingCommandCount(),
        row.getQuarantineConfirmedBy(),
        row.getQuarantineConfirmedAt(),
        row.getReleasedBy(),
        row.getReleasedAt(),
        traceUrl,
        cardTargets(cards),
        row.getAdminEdited(),
        row.getRebuildPending(),
        row.getRebuildPending() ? row.getRebuildPendingAt() : null,
        row.getRebuildPending() ? rebuildMarks.origin() : null,
        rebuildMarks.revisitView());
  }

  /**
   * 카드 지목 — 근원 축과 근원 방식 가능 여부를 함께 싣는다.
   *
   * <p>같은 사실이 낸 카드 수는 이 뷰 안에서만 센다. 추론 보드처럼 사실 하나가 칸 여럿을 싣는 블록에서 카드 삭제가 함께 지우는 수를 화면이 미리 알린다.
   */
  private List<CardTarget> cardTargets(List<ReviewCardTargetView> cards) {
    Map<String, Long> perFact =
        cards.stream()
            .map(ReviewCardTargetView::getFoldKey)
            .filter(foldKey -> foldKey != null && !foldKey.isBlank())
            .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
    return cards.stream().map(card -> cardTarget(card, perFact)).toList();
  }

  private CardTarget cardTarget(ReviewCardTargetView card, Map<String, Long> perFact) {
    List<CardSources.Source> sources = CardSources.parse(objectMapper, card.getSources());
    return new CardTarget(
        card.getViewPath(),
        card.getEditableFields(),
        card.getFoldKey(),
        card.getFactPath(),
        card.getEpisodeOrdinal(),
        perFact.getOrDefault(card.getFoldKey() == null ? "" : card.getFoldKey(), 1L).intValue(),
        SourceCorrectionPolicy.sourceEditable(
            card.getFoldKey(), card.getEditableFields(), sources != null),
        SourceCorrectionPolicy.removable(card.getFoldKey()),
        sources == null
            ? null
            : sources.stream()
                .map(
                    source ->
                        new CardSource(
                            source.foldKey(),
                            source.episodeOrdinal(),
                            source.factPath(),
                            source.fields()))
                .toList());
  }

  /** 신호 6종 — 계약 열의 접두를 떼고 화면 어휘로. 순서가 곧 화면의 판단 항목 순서다. */
  private static Map<String, Boolean> signals(ReviewDetailRow row) {
    Map<String, Boolean> signals = new LinkedHashMap<>();
    signals.put(SIGNAL_FORWARD_BLEED, row.getSignalForwardBleed());
    signals.put(SIGNAL_HARNESS, row.getSignalHarness());
    signals.put(SIGNAL_ENRICHED_AUTO, row.getSignalEnrichedAuto());
    signals.put(SIGNAL_NAME_AUTO, row.getSignalNameAuto());
    signals.put(SIGNAL_MASKING_FALLBACK, row.getSignalMaskingFallback());
    signals.put(SIGNAL_ISOLATION, row.getSignalIsolation());
    return signals;
  }

  /** 하네스 사유 — 코드가 없으면 축 자체가 없다. 지적 목록은 마지막 수리 라운드 기록이라 싣지 않는다. */
  private HarnessReason harness(ReviewDetailRow row) {
    if (row.getHarnessReasonCode() == null) {
      return null;
    }
    JsonNode detail = node(row.getHarnessReasonDetail());
    return new HarnessReason(
        row.getHarnessReasonCode(),
        intOrNull(detail.path("rounds_attempted")),
        booleanOrFalse(detail.path("repair_adopted")));
  }

  /**
   * 전방 누출 사유 — 앵커는 delta별 목록을 평탄화하고 인용 검증 결과를 각 앵커에 복사한다.
   *
   * <p>좌표 둘 중 하나라도 없는 앵커는 싣지 않는다. 좌표를 0으로 지어내면 화면이 «0화 0줄»을 근거로 그린다.
   */
  private ForwardBleedReason forwardBleed(ReviewDetailRow row) {
    if (row.getForwardBleedReasonCode() == null) {
      return null;
    }
    List<Evidence> evidence = new ArrayList<>();
    for (JsonNode delta : elements(node(row.getForwardBleedReasonDetail()).path("deltas"))) {
      boolean valid = booleanOrFalse(delta.path("evidence_valid"));
      for (JsonNode anchor : elements(delta.path("evidence"))) {
        Integer line = intOrNull(anchor.path("line"));
        Integer futureOrdinal = intOrNull(anchor.path("future_ordinal"));
        if (line != null && futureOrdinal != null) {
          evidence.add(new Evidence(line, futureOrdinal, valid));
        }
      }
    }
    return new ForwardBleedReason(evidence, evidenceFacts(row.getForwardBleedEvidenceFacts()));
  }

  /** 미래 사실 번역 — 열이 비면 {@code null}이고, 회차가 없는 항목은 싣지 않는다. 발췌줄·사유 갈래는 옮기지 않는다. */
  private List<EvidenceFact> evidenceFacts(String json) {
    JsonNode facts = readJson(json);
    if (facts == null || !facts.isArray()) {
      return null;
    }
    List<EvidenceFact> translated = new ArrayList<>();
    for (JsonNode fact : facts) {
      Integer futureOrdinal = intOrNull(fact.path("future_ordinal"));
      if (futureOrdinal != null) {
        translated.add(
            new EvidenceFact(
                futureOrdinal,
                textOrEmpty(fact.path("source")),
                textOrEmpty(fact.path("content"))));
      }
    }
    return translated;
  }

  /** 격리 사유 — 계약 위반 메시지를 앞에, 그 밖의 메시지를 뒤에 잇는다. 둘 다 없으면 목록 자체가 없다. */
  private IsolationReason isolation(ReviewDetailRow row) {
    if (row.getIsolationReasonCode() == null) {
      return null;
    }
    JsonNode detail = node(row.getIsolationReasonDetail());
    JsonNode contractErrors = detail.path("contract_errors");
    JsonNode errors = detail.path("errors");
    List<String> merged = null;
    if (contractErrors.isArray() || errors.isArray()) {
      merged = new ArrayList<>(strings(contractErrors));
      merged.addAll(strings(errors));
    }
    return new IsolationReason(
        row.getIsolationReasonCode(), textOrEmpty(detail.path("marker")), merged);
  }

  /** 품질 판정 — 지적 목록의 {@code null}은 그대로 {@code null}이다. */
  private Quality quality(String decision, String stopReason, String findingsJson) {
    return new Quality(decision, stopReason, findings(findingsJson));
  }

  /** 원어 형제 판정 — 세 열이 전부 비면 원어 행이라 축 자체가 {@code null}이다. */
  private Quality sourceQuality(ReviewDetailRow row) {
    if (row.getSourceQualityDecision() == null
        && row.getSourceQualityStopReason() == null
        && row.getSourceQualityFindings() == null) {
      return null;
    }
    return quality(
        row.getSourceQualityDecision(),
        row.getSourceQualityStopReason(),
        row.getSourceQualityFindings());
  }

  private List<Finding> findings(String json) {
    JsonNode findings = readJson(json);
    if (findings == null || !findings.isArray()) {
      return null;
    }
    List<Finding> translated = new ArrayList<>();
    for (JsonNode finding : findings) {
      translated.add(
          new Finding(
              textOrEmpty(finding.path("criterion")),
              textOrEmpty(finding.path("target")),
              textOrEmpty(finding.path("reason")),
              blankToNull(textOrEmpty(finding.path("repair_note")))));
    }
    return translated;
  }

  /** 환각 자문 — 발췌는 delta 순서대로 이은 한 목록이고, 인용 영속 이전 채점분은 빈 목록이다. */
  private Hallucination hallucination(ReviewDetailRow row) {
    if (row.getAdvisoryScoreReasonCode() == null) {
      return null;
    }
    JsonNode detail = node(row.getAdvisoryScoreReasonDetail());
    List<String> claims = new ArrayList<>();
    for (JsonNode delta : elements(detail.path("deltas"))) {
      claims.addAll(strings(delta.path("claims")));
    }
    return new Hallucination(
        row.getAdvisoryScoreReasonCode(), intOrNull(detail.path("hallucination_count")), claims);
  }

  /** 원문을 연다. 없으면 {@code null} — 결손을 빈 객체로 위장하지 않는다. */
  private JsonNode readJson(String json) {
    return json == null ? null : objectMapper.readTree(json);
  }

  /** 원문을 열되 없으면 빈 노드 — 안쪽 키를 안전하게 더듬을 때 쓴다. */
  private JsonNode node(String json) {
    JsonNode parsed = readJson(json);
    return parsed == null ? MissingNode.getInstance() : parsed;
  }

  private static Iterable<JsonNode> elements(JsonNode node) {
    return node.isArray() ? node : List.of();
  }

  private static List<String> strings(JsonNode array) {
    List<String> values = new ArrayList<>();
    for (JsonNode element : elements(array)) {
      if (element.isTextual()) {
        values.add(element.stringValue());
      }
    }
    return values;
  }

  private static Integer intOrNull(JsonNode node) {
    return node.isIntegralNumber() ? node.intValue() : null;
  }

  private static boolean booleanOrFalse(JsonNode node) {
    return node.isBoolean() && node.booleanValue();
  }

  private static String textOrEmpty(JsonNode node) {
    return node.isTextual() ? node.stringValue() : "";
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }
}
