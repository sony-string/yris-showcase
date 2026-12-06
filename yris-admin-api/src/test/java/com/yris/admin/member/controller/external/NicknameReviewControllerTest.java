package com.yris.admin.member.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.member.dto.interdomain.command.ConfirmNicknameReviewCommand;
import com.yris.admin.member.dto.interdomain.query.NicknameReviewPageQuery;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewPageResult;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewRowResult;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewRowResult.Thresholds;
import com.yris.admin.member.exception.MemberException;
import com.yris.admin.member.service.NicknameReviewService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * 닉네임 검토 엔드포인트의 HTTP 경계 — 응답 모양(키 14개·null 포함·숫자 점수), 파라미터를 받은 그대로 넘기는가, service 에 닿기 전에 끊기는 요청과 DB
 * 실패가 어떤 슬러그로 나가는가.
 *
 * <p>조회·잠금·기록 순서는 통합 테스트({@code NicknameReviewListIT}·{@code NicknameReviewConfirmIT})가 실제 표 위에서
 * 본다.
 */
@WebMvcTest(NicknameReviewController.class)
@Import(AdminSessionTestSupport.class)
class NicknameReviewControllerTest {

  private static final String UID = "01999a4e-7c3b-7d21-9f40-2b6c1e8a5d07";
  private static final String CONFIRM_PATH = "/v1/nickname-reviews/" + UID + "/confirm";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private NicknameReviewService nicknameReviewService;

  @Nested
  @DisplayName("응답 모양")
  class ResponseShape {

    @Test
    @DisplayName("목록 — 봉투 키 넷, 행 키 14개(미확인의 reviewed* 셋은 null 로 실린다), 점수는 JSON 숫자 그대로")
    void rendersPageEnvelopeAndRow() {
      given(nicknameReviewService.page(any()))
          .willReturn(new NicknameReviewPageResult(List.of(unreviewedRow()), 1, 50, 1));

      assertThat(mvc.get().uri("/v1/nickname-reviews").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"items":[{"uid":"%s","nickname":"아리스","nicknameCode":"000123",
                "judgedNickname":"아리스","inappropriate":0.4900,"political":0.0000,
                "impersonation":0.0200,"maxScore":0.4900,
                "thresholds":{"inappropriate":0.650,"political":0.300,"impersonation":0.800},
                "judgedAt":"2026-10-19T08:30:00Z","status":"UNREVIEWED",
                "reviewedAt":null,"reviewedBy":null,"reviewedVia":null}],
               "page":1,"size":50,"totalCount":1}
              """
                  .formatted(UID));
    }

    @Test
    @DisplayName("목록 — 쿼리 파라미터를 받은 그대로(문자열) service 로 넘긴다, 모르는 파라미터는 무시")
    void passesQueryParametersUntouched() {
      given(nicknameReviewService.page(any()))
          .willReturn(new NicknameReviewPageResult(List.of(), 2, 50, 0));

      assertThat(
              mvc.get()
                  .uri("/v1/nickname-reviews")
                  .param("status", " ALL ")
                  .param("page", "2")
                  .param("size", "50")
                  .param("sort", "x")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<NicknameReviewPageQuery> captor =
          ArgumentCaptor.forClass(NicknameReviewPageQuery.class);
      then(nicknameReviewService).should().page(captor.capture());
      assertThat(captor.getValue()).isEqualTo(new NicknameReviewPageQuery(" ALL ", "2", "50"));
    }

    @Test
    @DisplayName("확인 — 응답은 갱신된 한 줄(키 14개), 행위자는 세션에서 온다(본문의 actorName 무시)")
    void rendersConfirmedRowAndTakesActorFromSession() {
      given(nicknameReviewService.confirm(any())).willReturn(reviewedRow());

      assertThat(
              post(
                  CONFIRM_PATH,
                  MediaType.APPLICATION_JSON,
                  "{\"actorName\":\"admin-evil\",\"judgedNickname\":\"아리스\"}"))
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"uid":"%s","nickname":"아리스","nicknameCode":"000123",
               "judgedNickname":"아리스","inappropriate":0.4900,"political":0.0000,
               "impersonation":0.0200,"maxScore":0.4900,
               "thresholds":{"inappropriate":0.650,"political":0.300,"impersonation":0.800},
               "judgedAt":"2026-10-19T08:30:00Z","status":"REVIEWED",
               "reviewedAt":"2026-10-20T01:00:00.123456Z","reviewedBy":"admin-example",
               "reviewedVia":"CONFIRM"}
              """
                  .formatted(UID));

      ArgumentCaptor<ConfirmNicknameReviewCommand> captor =
          ArgumentCaptor.forClass(ConfirmNicknameReviewCommand.class);
      then(nicknameReviewService).should().confirm(captor.capture());
      assertThat(captor.getValue())
          .isEqualTo(new ConfirmNicknameReviewCommand(UID, "아리스", ACCOUNT_ID));
    }
  }

  @Nested
  @DisplayName("실패 슬러그")
  class FailureSlugs {

    @Test
    @DisplayName("확인 본문이 깨진 JSON·빈 본문이면 400 invalid-request, service 0회")
    void rejectsUnreadableBody() {
      for (String body : new String[] {"{\"judgedNickname\":", ""}) {
        assertThat(post(CONFIRM_PATH, MediaType.APPLICATION_JSON, body))
            .as("본문 %s", body)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
      verifyNoInteractions(nicknameReviewService);
    }

    @Test
    @DisplayName("확인에 text/plain 이면 415 invalid-request, service 0회")
    void rejectsNonJsonBody() {
      assertThat(post(CONFIRM_PATH, MediaType.TEXT_PLAIN, "{\"judgedNickname\":\"아리스\"}"))
          .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      verifyNoInteractions(nicknameReviewService);
    }

    @Test
    @DisplayName("service 실패가 계약 슬러그로 나간다 — invalid-query 400 · not-found 404 · stale 409")
    void mapsMemberExceptions() {
      willThrow(MemberException.invalidQuery("status")).given(nicknameReviewService).page(any());
      assertThat(
              mvc.get()
                  .uri("/v1/nickname-reviews?status=PENDING")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");

      willThrow(MemberException.nicknameReviewNotFound())
          .given(nicknameReviewService)
          .confirm(any());
      assertThat(post(CONFIRM_PATH, MediaType.APPLICATION_JSON, "{\"judgedNickname\":\"아리스\"}"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("nickname-review-not-found");

      willThrow(MemberException.nicknameReviewStale()).given(nicknameReviewService).confirm(any());
      assertThat(post(CONFIRM_PATH, MediaType.APPLICATION_JSON, "{\"judgedNickname\":\"아리스\"}"))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("nickname-review-stale");
    }

    @Test
    @DisplayName("DB 연결 실패 — 목록·확인 모두 503 upstream-unavailable(같은 패키지의 MemberUpstreamAdvice)")
    void mapsConnectionFailureTo503() {
      CannotCreateTransactionException failure =
          new CannotCreateTransactionException("connection refused");
      willThrow(failure).given(nicknameReviewService).page(any(NicknameReviewPageQuery.class));
      willThrow(failure)
          .given(nicknameReviewService)
          .confirm(any(ConfirmNicknameReviewCommand.class));

      List<MvcTestResult> results =
          List.of(
              mvc.get().uri("/v1/nickname-reviews").session(authenticatedSession()).exchange(),
              post(CONFIRM_PATH, MediaType.APPLICATION_JSON, "{\"judgedNickname\":\"아리스\"}"));

      for (MvcTestResult result : results) {
        assertThat(result)
            .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("upstream-unavailable");
        assertThat(result)
            .bodyJson()
            .extractingPath("$.detail")
            .isEqualTo("database unavailable: CannotCreateTransactionException");
      }
    }
  }

  /** 판정 당시 질문별 기준값 — 세 칸을 서로 다르게 둬 자리가 바뀌면 드러난다. */
  private static Thresholds thresholds() {
    return new Thresholds(
        new BigDecimal("0.650"), new BigDecimal("0.300"), new BigDecimal("0.800"));
  }

  private static NicknameReviewRowResult unreviewedRow() {
    return new NicknameReviewRowResult(
        UID,
        "아리스",
        "000123",
        "아리스",
        new BigDecimal("0.4900"),
        new BigDecimal("0.0000"),
        new BigDecimal("0.0200"),
        new BigDecimal("0.4900"),
        thresholds(),
        Instant.parse("2026-10-19T08:30:00Z"),
        "UNREVIEWED",
        null,
        null,
        null);
  }

  private static NicknameReviewRowResult reviewedRow() {
    return new NicknameReviewRowResult(
        UID,
        "아리스",
        "000123",
        "아리스",
        new BigDecimal("0.4900"),
        new BigDecimal("0.0000"),
        new BigDecimal("0.0200"),
        new BigDecimal("0.4900"),
        thresholds(),
        Instant.parse("2026-10-19T08:30:00Z"),
        "REVIEWED",
        Instant.parse("2026-10-20T01:00:00.123456Z"),
        "admin-example",
        "CONFIRM");
  }

  private MvcTestResult post(String uri, MediaType contentType, String body) {
    return mvc.post()
        .uri(uri)
        .session(authenticatedSession(ACCOUNT_ID, Instant.parse("2026-08-16T00:00:00Z")))
        .contentType(contentType)
        .content(body)
        .exchange();
  }
}
