package com.yris.admin.enrichment.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import com.yris.admin.enrichment.dto.interdomain.command.CancelEnrichmentDecisionCommand;
import com.yris.admin.enrichment.dto.interdomain.command.EnrichmentDecisionCommand;
import com.yris.admin.enrichment.dto.interdomain.query.EnrichmentCandidateQuery;
import com.yris.admin.enrichment.dto.interdomain.result.EnrichmentCandidatePageResult;
import com.yris.admin.enrichment.service.EnrichmentService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 보강 후보 탭의 HTTP 경계 — <strong>칸 이름이 그대로 나가고 {@code jsonb} 세 칸이 문자열이 아니라 값으로 실리는가</strong>.
 *
 * <p>판정은 목으로 가린다. 여기서 보는 것은 판정이 나른 값의 직렬화와 <strong>무엇이 service까지 가는가</strong>이고, 판정 자체는 통합 테스트가 실제
 * 계약 표면 위에서 본다.
 *
 * <p>파라미터가 손대지 않은 채 service까지 가는지도 함께 본다 — 컨트롤러가 문자열을 미리 해석하면 형식 위반의 거절 사유가 카탈로그 밖 문면으로 덮인다.
 */
@WebMvcTest(EnrichmentController.class)
@Import(AdminSessionTestSupport.class)
class EnrichmentControllerTest {

  private static final String CANDIDATES = "/v1/anime/21/enrichment-candidates";
  private static final UUID CANDIDATE_ID = UUID.fromString("f433622e-bcec-5b1a-875f-ecdaa567cc20");
  private static final String DECISIONS = CANDIDATES + "/" + CANDIDATE_ID + "/decisions";
  private static final String DECISION = CANDIDATES + "/" + CANDIDATE_ID + "/decision";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private EnrichmentService enrichmentService;

  @Nested
  @DisplayName("직렬화")
  class Serialization {

    /** 케이스 3·4의 응답 형태 — 18칸이 계약 이름으로 실리고 JSON 세 칸은 값이다. */
    @Test
    @DisplayName("카드 행 18칸이 실리고 JSON 칸이 객체·배열로 나간다")
    void serializesRowsWithRawJson() {
      given(enrichmentService.candidates(any()))
          .willReturn(
              new EnrichmentCandidatePageResult(
                  List.of(
                      new EnrichmentCandidatePageResult.Row(
                          CANDIDATE_ID.toString(),
                          1,
                          "나는 루피!",
                          "ability-table",
                          new BigDecimal("0.910"),
                          new BigDecimal("0.850"),
                          "루피는 고무 인간이다.",
                          "{\"content\": \"루피는 고무 인간이다.\", \"block_type\": \"ability-table\"}",
                          List.of(363, 364),
                          "[\"21:character:luffy\"]",
                          true,
                          true,
                          true,
                          false,
                          true,
                          "round0_unsafe",
                          "[{\"criterion\": \"specificity\"}]",
                          "promote")),
                  2,
                  50,
                  47L));

      assertThat(mvc.get().uri(CANDIDATES).session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"candidateId": "f433622e-bcec-5b1a-875f-ecdaa567cc20",
                          "episodeN": 1, "targetLabel": "나는 루피!",
                          "blockType": "ability-table",
                          "confidenceScore": 0.910, "thresholdT": 0.850,
                          "candidateContent": "루피는 고무 인간이다.",
                          "candidatePayload": {"content": "루피는 고무 인간이다.",
                                               "block_type": "ability-table"},
                          "citationLines": [363, 364],
                          "entityRefs": ["21:character:luffy"],
                          "conditionLineCite": true, "conditionConfidence": true,
                          "conditionNoForwardBleed": true, "conditionHarness": false,
                          "conditionNoNewEntity": true,
                          "harnessStopReason": "round0_unsafe",
                          "harnessFindings": [{"criterion": "specificity"}],
                          "decision": "promote"}],
               "page": 2, "size": 50, "totalCount": 47}
              """);
    }

    /** 케이스 5 — 빈 값이 서버에서 뭉치지 않는다. */
    @Test
    @DisplayName("null 칸이 null로, 빈 문자열이 빈 문자열로 나간다")
    void keepsEmptyValuesApart() {
      given(enrichmentService.candidates(any()))
          .willReturn(
              new EnrichmentCandidatePageResult(
                  List.of(
                      new EnrichmentCandidatePageResult.Row(
                          CANDIDATE_ID.toString(),
                          1,
                          null,
                          "ability-table",
                          null,
                          null,
                          "",
                          "{}",
                          List.of(),
                          "[]",
                          false,
                          false,
                          false,
                          false,
                          false,
                          null,
                          "[]",
                          "none")),
                  1,
                  20,
                  1L));

      assertThat(mvc.get().uri(CANDIDATES).session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"candidateId": "f433622e-bcec-5b1a-875f-ecdaa567cc20",
                          "episodeN": 1, "targetLabel": null,
                          "blockType": "ability-table",
                          "confidenceScore": null, "thresholdT": null,
                          "candidateContent": "",
                          "candidatePayload": {}, "citationLines": [], "entityRefs": [],
                          "conditionLineCite": false, "conditionConfidence": false,
                          "conditionNoForwardBleed": false, "conditionHarness": false,
                          "conditionNoNewEntity": false,
                          "harnessStopReason": null, "harnessFindings": [],
                          "decision": "none"}],
               "page": 1, "size": 20, "totalCount": 1}
              """);
    }
  }

  @Nested
  @DisplayName("파라미터와 본문")
  class Inputs {

    /** 좁히기·쪽 파라미터는 해석 없이 그대로 service까지 간다. */
    @Test
    @DisplayName("쿼리 파라미터가 원문 그대로 service에 도착한다")
    void passesRawQueryParameters() {
      given(enrichmentService.candidates(any()))
          .willReturn(new EnrichmentCandidatePageResult(List.of(), 1, 20, 0L));

      mvc.get()
          .uri(
              CANDIDATES
                  + "?episodeFrom=3&episodeTo=5&blockType=timeline&failedCondition=harness"
                  + "&page=abc&size=999")
          .session(authenticatedSession())
          .exchange();

      ArgumentCaptor<EnrichmentCandidateQuery> captor =
          ArgumentCaptor.forClass(EnrichmentCandidateQuery.class);
      then(enrichmentService).should().candidates(captor.capture());
      assertThat(captor.getValue())
          .isEqualTo(
              new EnrichmentCandidateQuery(21L, "3", "5", "timeline", "harness", "abc", "999"));
    }

    /** 케이스 27·37 — 본문에 칸이 없는 값은 통로가 없고, 행위자는 세션에서만 온다. */
    @Test
    @DisplayName("교정값·지침·행위자 칸은 명령에 실리지 않고 행위자는 세션 이름이다")
    void takesActorFromSessionOnly() {
      mvc.post()
          .uri(DECISIONS)
          .session(authenticatedSession())
          .contentType(MediaType.APPLICATION_JSON)
          .content(
              """
              {"decision":"promote","reason":"맞다","correction":{"display_ko":"침입"},\
              "instruction":"다시 뽑아라","actorName":"남의이름"}""")
          .exchange();

      ArgumentCaptor<EnrichmentDecisionCommand> captor =
          ArgumentCaptor.forClass(EnrichmentDecisionCommand.class);
      then(enrichmentService).should().decide(captor.capture());
      assertThat(captor.getValue())
          .isEqualTo(
              new EnrichmentDecisionCommand(
                  21L, CANDIDATE_ID, "promote", "맞다", AdminSessionTestSupport.ACCOUNT_ID));
    }

    /** 케이스 38 — 회수도 행위자를 세션에서만 받는다. */
    @Test
    @DisplayName("회수의 행위자도 세션 이름이다")
    void takesCancelActorFromSession() {
      mvc.method(HttpMethod.DELETE)
          .uri(DECISION)
          .session(authenticatedSession())
          .contentType(MediaType.APPLICATION_JSON)
          .content("{\"reason\":\"잘못 눌렀다\",\"actorName\":\"남의이름\"}")
          .exchange();

      ArgumentCaptor<CancelEnrichmentDecisionCommand> captor =
          ArgumentCaptor.forClass(CancelEnrichmentDecisionCommand.class);
      then(enrichmentService).should().cancelDecision(captor.capture());
      assertThat(captor.getValue())
          .isEqualTo(
              new CancelEnrichmentDecisionCommand(
                  21L, CANDIDATE_ID, "잘못 눌렀다", AdminSessionTestSupport.ACCOUNT_ID));
    }

    /** 회수 본문은 전체가 선택이다 — 본문 없는 요청이 곧 「사유를 적지 않은 정상 회수」다. */
    @Test
    @DisplayName("본문 없는 회수도 200이고 사유는 비어 간다")
    void acceptsCancelWithoutBody() {
      assertThat(
              mvc.method(HttpMethod.DELETE)
                  .uri(DECISION)
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<CancelEnrichmentDecisionCommand> captor =
          ArgumentCaptor.forClass(CancelEnrichmentDecisionCommand.class);
      then(enrichmentService).should().cancelDecision(captor.capture());
      assertThat(captor.getValue().reason()).isNull();
    }

    /** 성공 응답은 빈 바디다 — 계약이 돌려준 명령 번호를 싣지 않는다. */
    @Test
    @DisplayName("적재·회수의 성공 응답이 빈 바디 200이다")
    void answersWritesWithEmptyBody() {
      assertThat(
              mvc.post()
                  .uri(DECISIONS)
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"promote\"}")
                  .exchange())
          .hasStatusOk()
          .bodyText()
          .isEmpty();
    }

    /** 형태가 깨진 후보 식별자는 프레임워크의 400이고 슬러그는 카탈로그가 덮는다. */
    @Test
    @DisplayName("후보 식별자가 UUID가 아니면 400 invalid-request")
    void rejectsMalformedCandidateId() {
      assertThat(
              mvc.post()
                  .uri(CANDIDATES + "/not-a-uuid/decisions")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"decision\":\"promote\"}")
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
  }
}
