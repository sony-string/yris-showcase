package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository.ReviewDetailRow;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.Evidence;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.EvidenceFact;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult.Finding;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * 계약 열 → 응답 필드 번역 규칙 — 값은 가공하지 않고 <strong>결손만 규칙대로</strong> 채우는가.
 *
 * <p>사유 3축은 코드가 없으면 축 자체가 없고, 그 밖의 자리는 키를 두고 값만 비며, 목록 자리는 결손이 빈 목록이다. 품질 지적의 {@code null}은 «기록
 * 없음»이라 빈 배열로 바꾸지 않는다.
 */
class ReviewDetailTranslatorTest {

  private final ReviewDetailTranslator translator = new ReviewDetailTranslator(new ObjectMapper());

  @Nested
  @DisplayName("사유 3축")
  class Reasons {

    @Test
    @DisplayName("사유 코드가 없으면 축이 없다")
    void omitsAxesWithoutCode() {
      ReviewViewDetailResult result = translate(row());

      assertThat(result.reasons().harness()).isNull();
      assertThat(result.reasons().forwardBleed()).isNull();
      assertThat(result.reasons().isolation()).isNull();
    }

    /** 지적 목록은 마지막 수리 라운드 기록이라 싣지 않는다 — 지적의 단일 소스는 품질 판정이다. */
    @Test
    @DisplayName("하네스 사유는 코드·라운드·채택 여부 셋뿐이고 결손은 null·false다")
    void harnessCarriesThreeFields() {
      ReviewDetailRow row = row();
      given(row.getHarnessReasonCode()).willReturn("no_progress");
      given(row.getHarnessReasonDetail())
          .willReturn(
              "{\"rounds_attempted\": 2, \"repair_adopted\": true,"
                  + " \"findings\": [{\"criterion\": \"c\", \"target\": \"t\"}]}");
      assertThat(translate(row).reasons().harness())
          .isEqualTo(new ReviewViewDetailResult.HarnessReason("no_progress", 2, true));

      given(row.getHarnessReasonDetail()).willReturn(null);
      assertThat(translate(row).reasons().harness())
          .isEqualTo(new ReviewViewDetailResult.HarnessReason("no_progress", null, false));
    }

    @Test
    @DisplayName("누출 사유는 앵커를 평탄화하고 인용 검증 결과를 앵커마다 복사한다")
    void flattensForwardBleedEvidence() {
      ReviewDetailRow row = row();
      given(row.getForwardBleedReasonCode()).willReturn("delta_evidence");
      given(row.getForwardBleedReasonDetail())
          .willReturn(
              "{\"deltas\": [{\"delta_id\": \"d1\", \"evidence_valid\": true,"
                  + " \"evidence\": [{\"future_ordinal\": 3, \"line\": 22},"
                  + " {\"future_ordinal\": 4, \"line\": 5}]},"
                  + " {\"delta_id\": \"d2\", \"evidence_valid\": false,"
                  + " \"evidence\": [{\"future_ordinal\": 9, \"line\": 1}, {\"line\": 7}]}]}");
      given(row.getForwardBleedEvidenceFacts())
          .willReturn(
              "[{\"future_ordinal\": 3, \"line\": 22, \"source\": \"subtitle\","
                  + " \"fact_type\": \"event\", \"content\": \"조로가 합류한다\", \"delta_claim\": \"x\"}]");

      ReviewViewDetailResult.ForwardBleedReason reason = translate(row).reasons().forwardBleed();

      assertThat(reason.evidence())
          .containsExactly(
              new Evidence(22, 3, true), new Evidence(5, 4, true), new Evidence(1, 9, false));
      assertThat(reason.evidenceFacts())
          .containsExactly(new EvidenceFact(3, "subtitle", "조로가 합류한다"));
    }

    @Test
    @DisplayName("누출 사유의 근거 결손은 빈 목록, 사실 번역 결손은 null이다")
    void forwardBleedDefaults() {
      ReviewDetailRow row = row();
      given(row.getForwardBleedReasonCode()).willReturn("evidence_missing");

      ReviewViewDetailResult.ForwardBleedReason reason = translate(row).reasons().forwardBleed();

      assertThat(reason.evidence()).isEmpty();
      assertThat(reason.evidenceFacts()).isNull();
    }

    @Test
    @DisplayName("격리 사유는 계약 위반 메시지를 앞에 잇고 둘 다 없으면 목록이 null이다")
    void isolationMergesErrorLists() {
      ReviewDetailRow row = row();
      given(row.getIsolationReasonCode()).willReturn("overlay_schema_reject");
      given(row.getIsolationReasonDetail())
          .willReturn(
              "{\"marker\": \"schema_reject\", \"contract_errors\": [\"view.x: required\"],"
                  + " \"errors\": [\"boom\"], \"overlay_failed\": true}");
      assertThat(translate(row).reasons().isolation())
          .isEqualTo(
              new ReviewViewDetailResult.IsolationReason(
                  "overlay_schema_reject", "schema_reject", List.of("view.x: required", "boom")));

      given(row.getIsolationReasonDetail()).willReturn("{}");
      assertThat(translate(row).reasons().isolation())
          .isEqualTo(new ReviewViewDetailResult.IsolationReason("overlay_schema_reject", "", null));
    }
  }

  @Nested
  @DisplayName("참고 축")
  class Advisory {

    /** {@code null}은 «채점 기록 자체가 없음»이고 {@code []}는 «채점했는데 지적 없음»이다 — 합치면 무판정이 합격으로 읽힌다. */
    @Test
    @DisplayName("품질 지적의 null은 보존하고 빈 배열은 빈 목록이다")
    void preservesNullFindings() {
      ReviewDetailRow row = row();
      assertThat(translate(row).quality().findings()).isNull();

      given(row.getQualityFindings()).willReturn("[]");
      assertThat(translate(row).quality().findings()).isEmpty();

      given(row.getQualityDecision()).willReturn("fail");
      given(row.getQualityFindings())
          .willReturn(
              "[{\"criterion\": \"summary_faithfulness\", \"target\": \"악마의 열매\","
                  + " \"reason\": \"원문에 없다\", \"evidence_line\": 1, \"repair_note\": \"\"}]");
      assertThat(translate(row).quality().findings())
          .containsExactly(new Finding("summary_faithfulness", "악마의 열매", "원문에 없다", null));
    }

    @Test
    @DisplayName("원어 판정은 세 열이 전부 비면 null이고 아니면 품질과 같은 규칙이다")
    void sourceQualityIsNullForSourceRows() {
      ReviewDetailRow row = row();
      assertThat(translate(row).sourceQuality()).isNull();

      given(row.getSourceQualityDecision()).willReturn("fail");
      given(row.getSourceQualityStopReason()).willReturn("k_reached");
      given(row.getSourceQualityFindings()).willReturn("[]");
      assertThat(translate(row).sourceQuality())
          .isEqualTo(new ReviewViewDetailResult.Quality("fail", "k_reached", List.of()));
    }

    @Test
    @DisplayName("환각 자문은 발췌를 delta 순서대로 잇고 결손은 null·빈 목록이다")
    void hallucinationFlattensClaims() {
      ReviewDetailRow row = row();
      assertThat(translate(row).hallucination()).isNull();

      given(row.getAdvisoryScoreReasonCode()).willReturn("hallucination");
      given(row.getAdvisoryScoreReasonDetail())
          .willReturn(
              "{\"hallucination_count\": 2, \"deltas\": [{\"delta_id\": \"a\", \"claims\": [\"x\"]},"
                  + " {\"delta_id\": \"b\", \"claims\": [\"y\", \"z\"]}]}");
      assertThat(translate(row).hallucination())
          .isEqualTo(
              new ReviewViewDetailResult.Hallucination("hallucination", 2, List.of("x", "y", "z")));

      given(row.getAdvisoryScoreReasonDetail()).willReturn("{\"hallucination_delta_ids\": []}");
      assertThat(translate(row).hallucination())
          .isEqualTo(new ReviewViewDetailResult.Hallucination("hallucination", null, List.of()));
    }
  }

  @Nested
  @DisplayName("스칼라·본문")
  class Scalars {

    @Test
    @DisplayName("신호 6종은 접두를 떼고 화면 어휘로 나가고 본문은 봉투째다")
    void translatesSignalsAndPayload() {
      ReviewDetailRow row = row();
      given(row.getSignalForwardBleed()).willReturn(true);
      given(row.getSignalIsolation()).willReturn(true);
      given(row.getPayload()).willReturn("{\"view\": {\"epNum\": 3}}");
      given(row.getMaskedSurfaces()).willReturn("[\"Roronoa Zoro\"]");
      given(row.getMaskTokenCount()).willReturn(1);
      given(row.getPayloadLen()).willReturn(852);
      given(row.getAdminEdited()).willReturn(true);
      given(row.getSourceStatus()).willReturn("draft");
      given(row.getPendingCommandCount()).willReturn(2L);

      ReviewViewDetailResult result = translate(row);

      assertThat(result.signals())
          .containsExactly(
              java.util.Map.entry("forwardBleed", true),
              java.util.Map.entry("harness", false),
              java.util.Map.entry("enrichedAuto", false),
              java.util.Map.entry("nameAuto", false),
              java.util.Map.entry("maskingFallback", false),
              java.util.Map.entry("isolation", true));
      assertThat(result.payload().path("view").path("epNum").intValue()).isEqualTo(3);
      assertThat(result.maskedSurfaces()).containsExactly("Roronoa Zoro");
      assertThat(result.maskTokenCount()).isEqualTo(1);
      assertThat(result.payloadLen()).isEqualTo(852);
      assertThat(result.adminEdited()).isTrue();
      assertThat(result.sourceStatus()).isEqualTo("draft");
      assertThat(result.pendingCommandCount()).isEqualTo(2);
      assertThat(result.generatedTraceUrl()).isEqualTo("https://langfuse.example/trace/run-1");
    }
  }

  private ReviewViewDetailResult translate(ReviewDetailRow row) {
    return translator.translate(
        row, List.of(), "https://langfuse.example/trace/run-1", new RebuildMarks(null, false));
  }

  /** 아무 기록도 없는 검증 대기 행 — 스텁하지 않은 자리는 {@code null}·{@code false}·0이다. */
  private static ReviewDetailRow row() {
    ReviewDetailRow row = mock(ReviewDetailRow.class);
    given(row.getStatus()).willReturn("validated");
    given(row.getPayload()).willReturn("{\"view\": {}}");
    given(row.getMaskedSurfaces()).willReturn("[]");
    return row;
  }
}
