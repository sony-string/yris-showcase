package com.yris.admin.inquiry.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import com.yris.admin.inquiry.dto.interdomain.command.ChangeInquiryStatusCommand;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryDetailResult;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryItemResult;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryPageResult;
import com.yris.admin.inquiry.exception.InquiryException;
import com.yris.admin.inquiry.service.InquiryService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 문의 처리 엔드포인트의 HTTP 경계 — 계약 필드가 그대로 나가는가, 실패가 어떤 슬러그로 나가는가.
 *
 * <p>조인·정렬·전이 판정은 통합 테스트가 실제 표 위에서 본다. 여기서 고정하는 것은 셋이다: null 값도 <b>키</b>는 남는가, 조회 위반과 본문 위반이 다른
 * 슬러그로 갈리는가, 수행자가 본문이 아니라 세션에서 오는가.
 */
@WebMvcTest({InquiryController.class, InquiryCategoryController.class})
@Import(AdminSessionTestSupport.class)
class InquiryControllerTest {

  private static final Instant CREATED_AT = Instant.parse("2026-09-14T03:00:00Z");

  @Autowired private MockMvcTester mvc;

  @MockitoBean private InquiryService inquiryService;

  @Nested
  @DisplayName("목록")
  class ListInquiries {

    @Test
    @DisplayName("값이 없는 칸도 키를 남긴다")
    void keepsKeysForAbsentValues() {
      given(inquiryService.page(any()))
          .willReturn(new InquiryPageResult(List.of(visitorItem()), 1, 10, 1));

      MvcTestResult result = get("/v1/inquiries");

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.items[0].assigneeAdminId").isNull();
      assertThat(result).bodyJson().extractingPath("$.items[0].report").isNull();
      assertThat(result).bodyJson().extractingPath("$.items[0].submitter.uid").isNull();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].submitter.emailStatus")
          .isEqualTo("not-provided");
      assertThat(result).bodyJson().extractingPath("$.totalCount").isEqualTo(1);
      assertThat(result).bodyJson().extractingPath("$.page").isEqualTo(1);
    }

    @Test
    @DisplayName("쿼리 위반은 400 invalid-query다")
    void reportsInvalidQuery() {
      willThrow(InquiryException.invalidQuery("status must be one of …"))
          .given(inquiryService)
          .page(any());

      assertThat(get("/v1/inquiries?status=typo"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }

    @Test
    @DisplayName("파라미터는 검증 전 원문 그대로 service로 내려간다")
    void passesParametersUntouched() {
      given(inquiryService.page(any())).willReturn(new InquiryPageResult(List.of(), 1, 10, 0));

      assertThat(
              get("/v1/inquiries?category=other&status=received&submitterUid=abc&page=2&size=50"))
          .hasStatusOk();

      var captor =
          org.mockito.ArgumentCaptor.forClass(
              com.yris.admin.inquiry.dto.interdomain.query.InquiryPageQuery.class);
      then(inquiryService).should().page(captor.capture());
      assertThat(captor.getValue().submitterUid()).isEqualTo("abc");
      assertThat(captor.getValue().size()).isEqualTo("50");
    }
  }

  @Nested
  @DisplayName("상세·전환")
  class DetailAndTransition {

    @Test
    @DisplayName("없는 문의는 404 inquiry-not-found다")
    void reportsNotFound() {
      willThrow(InquiryException.notFound("inquiry not found: 9"))
          .given(inquiryService)
          .detail(any());

      assertThat(get("/v1/inquiries/9"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("inquiry-not-found");
    }

    @Test
    @DisplayName("본문 위반은 400 invalid-request다")
    void reportsInvalidRequest() {
      willThrow(InquiryException.invalidRequest("status is required"))
          .given(inquiryService)
          .changeStatus(any());

      assertThat(post("/v1/inquiries/9/status", "{\"status\":\"typo\"}"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    @Test
    @DisplayName("허용되지 않는 전환은 409에 현재 상태와 담당자를 함께 싣는다")
    void reportsStatusConflict() {
      willThrow(
              InquiryException.statusConflict("inquiry 9 is in-progress", "in-progress", "admin-a"))
          .given(inquiryService)
          .changeStatus(any());

      MvcTestResult result = post("/v1/inquiries/9/status", "{\"status\":\"completed\"}");

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("inquiry-status-conflict");
      assertThat(result).bodyJson().extractingPath("$.currentStatus").isEqualTo("in-progress");
      assertThat(result).bodyJson().extractingPath("$.assigneeAdminId").isEqualTo("admin-a");
    }

    @Test
    @DisplayName("수행자는 본문이 아니라 세션에서 온다")
    void takesActorFromSession() {
      given(inquiryService.changeStatus(any())).willReturn(detail());

      assertThat(
              post(
                  "/v1/inquiries/9/status",
                  "{\"status\":\"in-progress\",\"actorName\":\"someone\"}"))
          .hasStatusOk();

      then(inquiryService)
          .should()
          .changeStatus(new ChangeInquiryStatusCommand(9L, "in-progress", null, ACCOUNT_ID));
    }

    @Test
    @DisplayName("전환 응답은 전환 뒤의 상세다")
    void answersWithDetail() {
      given(inquiryService.changeStatus(any())).willReturn(detail());

      MvcTestResult result = post("/v1/inquiries/9/status", "{\"status\":\"in-progress\"}");

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(9);
      assertThat(result).bodyJson().extractingPath("$.content").isEqualTo("문의 내용");
      assertThat(result).bodyJson().extractingPath("$.closingNote").isNull();
    }
  }

  @Nested
  @DisplayName("세션")
  class Session {

    @Test
    @DisplayName("세션이 없으면 401이고 service를 부르지 않는다")
    void rejectsUnauthenticatedRequest() {
      assertThat(mvc.get().uri("/v1/inquiries").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(mvc.get().uri("/v1/inquiry-categories").exchange())
          .hasStatus(HttpStatus.UNAUTHORIZED);

      then(inquiryService).shouldHaveNoInteractions();
    }
  }

  private static InquiryItemResult visitorItem() {
    return new InquiryItemResult(
        9L,
        "other",
        "기타",
        "received",
        "문의 내용",
        new InquiryItemResult.Submitter("visitor", null, null, null, null, "not-provided"),
        null,
        null,
        CREATED_AT,
        null);
  }

  private static InquiryDetailResult detail() {
    return new InquiryDetailResult(visitorItem(), null, "문의 내용", null, null, null, CREATED_AT);
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(authenticatedSession()).exchange();
  }

  private MvcTestResult post(String uri, String body) {
    return mvc.post()
        .uri(uri)
        .session(authenticatedSession())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }
}
