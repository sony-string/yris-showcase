package com.yris.admin.review.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import com.yris.admin.review.dto.interdomain.command.ConfirmQuarantineHoldCommand;
import com.yris.admin.review.dto.interdomain.command.EnqueueReviewCommand;
import com.yris.admin.review.dto.interdomain.command.PromoteViewsCommand;
import com.yris.admin.review.dto.interdomain.command.SelectActiveVersionCommand;
import com.yris.admin.review.dto.interdomain.query.ReviewQueueQuery;
import com.yris.admin.review.dto.interdomain.query.ViewVersionQuery;
import com.yris.admin.review.dto.interdomain.result.CommandEnqueueResult;
import com.yris.admin.review.dto.interdomain.result.ReviewQueueResult;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult;
import com.yris.admin.review.dto.interdomain.result.ViewVersionPayloadResult;
import com.yris.admin.review.dto.interdomain.result.ViewVersionsResult;
import com.yris.admin.review.exception.ReviewException;
import com.yris.admin.review.exception.ReviewException.Conflict;
import com.yris.admin.review.service.ReviewService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.ObjectMapper;

/**
 * 검수 작업대의 HTTP 경계 — <strong>계약 필드 이름과 상태코드가 그대로 나가는가</strong>.
 *
 * <p>service를 목으로 세운다. 판정은 통합 테스트가 실제 계약 위에서 보고, 여기서 보는 것은 값의 <strong>모양</strong>이다: 사유 축의 결손이 키
 * 부재로 나가는가, 값 없는 자리가 {@code null}로 실리는가, 본문이 봉투째 나가는가, 409의 확장 속성이 화면이 읽는 이름으로 실리는가, 행위자가 세션에서 오는가.
 */
@WebMvcTest({
  ReviewQueueController.class,
  ReviewViewController.class,
  ReviewCommandController.class
})
@Import(AdminSessionTestSupport.class)
class ReviewControllerTest {

  private static final String VIEW_KEY = "21:3:ko:timeline";

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @MockitoBean private ReviewService reviewService;

  @Nested
  @DisplayName("목록")
  class Queue {

    @Test
    @DisplayName("파라미터를 원문 그대로 넘기고 행을 계약 필드 이름으로 낸다")
    void serializesQueue() {
      given(reviewService.queue(new ReviewQueueQuery(21, "3", "ko", "true")))
          .willReturn(
              new ReviewQueueResult(
                  12,
                  List.of(
                      new ReviewQueueResult.Item(
                          VIEW_KEY,
                          "timeline",
                          "validated",
                          2,
                          false,
                          true,
                          Instant.parse("2026-10-20T03:00:00Z"),
                          "reveal",
                          true))));

      assertThat(
              mvc.get()
                  .uri("/v1/anime/21/views?boundary=3&lang=ko&unreviewedOnly=true")
                  .session(authenticatedSession()))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"maxBoundary": 12, "items": [{"viewKey": "21:3:ko:timeline", "blockType": "timeline",
                "status": "validated", "signalCount": 2, "isBatchApprovable": false,
                "rebuildPending": true, "rebuildPendingAt": "2026-10-20T03:00:00Z",
                "rebuildPendingOrigin": "reveal", "revisitView": true}]}
              """);
    }

    @Test
    @DisplayName("생략한 파라미터는 null로 내려가고 뷰가 없으면 maxBoundary가 null이다")
    void passesAbsentParametersAsNull() {
      given(reviewService.queue(new ReviewQueueQuery(21, null, "ko", null)))
          .willReturn(new ReviewQueueResult(null, List.of()));

      assertThat(mvc.get().uri("/v1/anime/21/views?lang=ko").session(authenticatedSession()))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"maxBoundary\": null, \"items\": []}");
    }
  }

  @Nested
  @DisplayName("상세")
  class Detail {

    @Test
    @DisplayName("사유 결손은 키 부재, 그 밖은 null, 본문은 봉투째, 게이트 키는 없다")
    void serializesDetailShape() {
      given(reviewService.detail(VIEW_KEY)).willReturn(detail());

      MvcTestResult result =
          mvc.get().uri("/v1/views/" + VIEW_KEY).session(authenticatedSession()).exchange();

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"status": "validated", "payload": {"view": {"epNum": 3}}, "payloadLen": 42,
               "signals": {"forwardBleed": false, "harness": true},
               "reasons": {"harness": {"code": "no_progress", "roundsAttempted": 1, "repairAdopted": false}},
               "quality": {"decision": null, "stopReason": null, "findings": null},
               "sourceQuality": null, "sourceStatus": "draft", "hallucination": null,
               "maskTokenCount": 2, "maskedSurfaces": ["Nami"], "pendingCommandCount": 1,
               "quarantineConfirmedBy": "admin-example3", "quarantineConfirmedAt": "2026-08-21T01:00:00Z",
               "releasedBy": "admin-example2", "releasedAt": "2026-08-20T01:00:00Z",
               "generatedTraceUrl": "https://langfuse.example/trace/run-1",
               "cardTargets": [{"viewPath": "timeline.0", "editableFields": ["title"],
                                "foldKey": "ev-1", "factPath": "timeline.0", "episodeOrdinal": 2,
                                "factCardCount": 1, "sourceEditable": true, "removable": true,
                                "sources": [{"foldKey": "ev-1", "episodeOrdinal": 2,
                                             "factPath": "timeline.0", "fields": {"title": "Raid"}}]}],
               "adminEdited": true, "rebuildPending": false, "rebuildPendingAt": null,
               "rebuildPendingOrigin": null, "revisitView": true}
              """);
      // 사유 축은 키 부재가 규칙이다 — null 키가 실리면 화면의 «사유 없음»과 «결손»이 같은 자리로 그려진다. 느슨한
      // 동등은 여분 키를 허용하므로 사유 객체만은 엄격하게 대조한다.
      assertThat(result)
          .bodyJson()
          .extractingPath("$.reasons")
          .isEqualTo(
              Map.of(
                  "harness",
                  Map.of("code", "no_progress", "roundsAttempted", 1, "repairAdopted", false)));
      assertThat(result)
          .bodyText()
          .doesNotContain("gate1Passed")
          .doesNotContain("gate2Passed")
          .doesNotContain("findings\":[")
          .contains("\"sourceQuality\":null");
    }

    /**
     * 화면은 콜론을 퍼센트 인코딩해 보낸다 — 경로 세그먼트 디코딩이 파서 앞에서 일어나야 같은 키다. 문자열 템플릿으로 주면 테스트 쪽이 퍼센트를 한 번 더 인코딩해
     * 컨테이너가 받는 모양과 달라지므로, 이미 인코딩된 경로를 {@link URI}로 그대로 싣는다.
     */
    @Test
    @DisplayName("퍼센트 인코딩된 뷰 키도 같은 키로 읽힌다")
    void decodesPercentEncodedViewKey() {
      given(reviewService.detail(VIEW_KEY)).willReturn(detail());

      assertThat(
              mvc.get()
                  .uri(URI.create("/v1/views/21%3A3%3Ako%3Atimeline"))
                  .session(authenticatedSession()))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.status")
          .isEqualTo("validated");
      then(reviewService).should().detail(VIEW_KEY);
    }

    @Test
    @DisplayName("판 이력은 본문 없이 계약 필드 이름으로 나가고 판 본문은 봉투째다")
    void serializesVersions() {
      given(reviewService.versions(VIEW_KEY))
          .willReturn(
              new ViewVersionsResult(
                  List.of(
                      new ViewVersionsResult.Item(
                          2, true, "draft", Instant.parse("2026-08-05T00:00:00Z"), null, true))));
      given(reviewService.version(new ViewVersionQuery(VIEW_KEY, "2")))
          .willReturn(
              new ViewVersionPayloadResult(
                  objectMapper.readTree("{\"view\": {\"note\": \"본문\"}}")));

      assertThat(
              mvc.get().uri("/v1/views/" + VIEW_KEY + "/versions").session(authenticatedSession()))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"version": 2, "isActive": true, "status": "draft",
                "createdAt": "2026-08-05T00:00:00Z", "versionPublishedAt": null, "adminEdited": true}]}
              """);
      assertThat(
              mvc.get()
                  .uri("/v1/views/" + VIEW_KEY + "/versions/2")
                  .session(authenticatedSession()))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"payload\": {\"view\": {\"note\": \"본문\"}}}");
    }
  }

  @Nested
  @DisplayName("조작")
  class Operations {

    @Test
    @DisplayName("전이는 빈 바디 200이고 행위자는 세션에서 온다")
    void promoteTakesActorFromSession() {
      assertThat(
              post(
                  "/v1/views/promote",
                  "{\"viewKeys\": [\"21:3:ko:timeline\"], \"targetStatus\": \"approved\", \"reason\": \"확인\"}"))
          .hasStatusOk()
          .bodyText()
          .isEmpty();

      ArgumentCaptor<PromoteViewsCommand> captor =
          ArgumentCaptor.forClass(PromoteViewsCommand.class);
      then(reviewService).should().promote(captor.capture());
      assertThat(captor.getValue())
          .isEqualTo(new PromoteViewsCommand(List.of(VIEW_KEY), "approved", "확인", ACCOUNT_ID));
    }

    @Test
    @DisplayName("전이 충돌 409는 conflicts 확장 속성을 싣는다")
    void promoteConflictCarriesConflicts() {
      willThrow(
              ReviewException.transitionConflict(
                  "blocked", List.of(new Conflict(VIEW_KEY, "source-not-approvable"))))
          .given(reviewService)
          .promote(any());

      assertThat(
              post(
                  "/v1/views/promote",
                  "{\"viewKeys\": [\"21:3:ko:timeline\"], \"targetStatus\": \"approved\"}"))
          .hasStatus(409)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "transition-conflict", "status": 409,
               "conflicts": [{"viewKey": "21:3:ko:timeline", "condition": "source-not-approvable"}]}
              """);
    }

    /** 계약 함수가 사유를 받지 않으므로 본문 없음과 {@code {}}는 같은 요청이다. */
    @Test
    @DisplayName("검역 유지 확인은 본문이 없어도 빈 객체여도 200이다")
    void holdAcceptsMissingAndEmptyBody() {
      assertThat(post("/v1/views/" + VIEW_KEY + "/hold-quarantine", null)).hasStatusOk();
      assertThat(post("/v1/views/" + VIEW_KEY + "/hold-quarantine", "{}")).hasStatusOk();
      assertThat(post("/v1/views/" + VIEW_KEY + "/hold-quarantine", "{\"reason\": \"확인\"}"))
          .hasStatusOk();

      then(reviewService)
          .should(org.mockito.Mockito.times(3))
          .confirmQuarantineHold(new ConfirmQuarantineHoldCommand(VIEW_KEY, ACCOUNT_ID));
    }

    @Test
    @DisplayName("대표 판 지정은 판 번호를 원문으로 넘기고 409는 reason 확장 속성을 싣는다")
    void selectActiveVersionCarriesReason() {
      assertThat(post("/v1/views/" + VIEW_KEY + "/active-version", "{\"version\": 3}"))
          .hasStatusOk();
      then(reviewService)
          .should()
          .selectActiveVersion(new SelectActiveVersionCommand(VIEW_KEY, 3, ACCOUNT_ID));

      willThrow(ReviewException.versionSelectConflict("suppressed", "suppressed"))
          .given(reviewService)
          .selectActiveVersion(any());
      assertThat(post("/v1/views/" + VIEW_KEY + "/active-version", "{\"version\": 3}"))
          .hasStatus(409)
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"type\": \"version-select-conflict\", \"reason\": \"suppressed\"}");
    }

    @Test
    @DisplayName("적재는 요청을 커맨드로 옮기고 식별자를 200에 싣는다")
    void enqueueMapsRequestAndReturnsIdentifier() {
      UUID commandId = UUID.fromString("1b4e28ba-2fa1-11d2-883f-0016d3cca427");
      given(reviewService.enqueue(any())).willReturn(new CommandEnqueueResult(commandId));

      assertThat(
              post(
                  "/v1/commands",
                  """
                  {"commandType": "delta_correct", "targetKey": {"viewKey": "21:3:ko:timeline"},
                   "reason": "오기", "correction": {"viewPath": "timeline.0", "correctedFields": {"title": "x"}}}
                  """))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"commandId\": \"1b4e28ba-2fa1-11d2-883f-0016d3cca427\"}");

      ArgumentCaptor<EnqueueReviewCommand> captor =
          ArgumentCaptor.forClass(EnqueueReviewCommand.class);
      then(reviewService).should().enqueue(captor.capture());
      Map<String, Object> correction = new LinkedHashMap<>();
      correction.put("viewPath", "timeline.0");
      correction.put("correctedFields", Map.of("title", "x"));
      assertThat(captor.getValue())
          .isEqualTo(
              new EnqueueReviewCommand(
                  "delta_correct", VIEW_KEY, "오기", null, correction, ACCOUNT_ID));
    }

    @Test
    @DisplayName("대상 키가 통째로 빠져도 형식 오류가 아니라 null 뷰 키로 내려간다")
    void enqueueWithoutTargetKeyReachesService() {
      given(reviewService.enqueue(any()))
          .willThrow(ReviewException.invalidQuery("viewKey is required"));

      assertThat(post("/v1/commands", "{\"commandType\": \"block_regen\", \"reason\": \"x\"}"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }
  }

  private MvcTestResult post(String uri, String body) {
    if (body == null) {
      return mvc.post().uri(uri).session(authenticatedSession()).exchange();
    }
    return mvc.post()
        .uri(uri)
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .session(authenticatedSession())
        .exchange();
  }

  private ReviewViewDetailResult detail() {
    Map<String, Boolean> signals = new LinkedHashMap<>();
    signals.put("forwardBleed", false);
    signals.put("harness", true);
    return new ReviewViewDetailResult(
        "validated",
        objectMapper.readTree("{\"view\": {\"epNum\": 3}}"),
        42,
        signals,
        new ReviewViewDetailResult.Reasons(
            new ReviewViewDetailResult.HarnessReason("no_progress", 1, false), null, null),
        new ReviewViewDetailResult.Quality(null, null, null),
        null,
        "draft",
        null,
        2,
        List.of("Nami"),
        1,
        "admin-example3",
        Instant.parse("2026-08-21T01:00:00Z"),
        "admin-example2",
        Instant.parse("2026-08-20T01:00:00Z"),
        "https://langfuse.example/trace/run-1",
        List.of(
            new ReviewViewDetailResult.CardTarget(
                "timeline.0",
                List.of("title"),
                "ev-1",
                "timeline.0",
                2,
                1,
                true,
                true,
                List.of(
                    new ReviewViewDetailResult.CardSource(
                        "ev-1", 2, "timeline.0", java.util.Map.of("title", "Raid"))))),
        true,
        false,
        null,
        null,
        true);
  }
}
