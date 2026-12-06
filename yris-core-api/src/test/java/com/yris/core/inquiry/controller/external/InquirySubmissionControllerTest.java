package com.yris.core.inquiry.controller.external;

import static com.yris.core.progress.AuthenticatedRequestConfig.HEADER;
import static com.yris.core.progress.AuthenticatedRequestConfig.USER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.inquiry.dto.interdomain.command.SubmitInquiryCommand;
import com.yris.core.inquiry.dto.interdomain.result.InquiryFormTypeResult;
import com.yris.core.inquiry.dto.interdomain.result.InquirySubmissionResult;
import com.yris.core.inquiry.service.InquiryCategoryService;
import com.yris.core.inquiry.service.InquirySubmissionService;
import com.yris.core.progress.AuthenticatedRequestConfig;
import com.yris.core.testsupport.CapturedLogs;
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

/**
 * 접수 본문이 폼 정의와 맞는지 보는 자리 — 웹 경계가 거르는 것 전부.
 *
 * <p>거절 사유를 응답으로 갈라 주지 않는 것이 계약이다: 어느 필드가 왜 틀렸는지 돌려주면 카테고리별 폼 구성을 요청만으로 탐색할 수 있다. 그래서 단언도 상태와
 * {@code type} 까지만 본다.
 */
@WebMvcTest({InquiryController.class, VisitorInquiryController.class})
@Import({
  AuthenticatedRequestConfig.class,
  InquirySubmissionReader.class,
  HoneypotResponseAdvice.class
})
class InquirySubmissionControllerTest {

  private static final String MEMBER_URI = "/v1/inquiries/partnership";
  private static final String VISITOR_URI = "/v1/visitors/inquiries/partnership";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private InquiryCategoryService inquiryCategoryService;
  @MockitoBean private InquirySubmissionService inquirySubmissionService;

  @Nested
  @DisplayName("회원 접수")
  class MemberSubmission {

    @Test
    @DisplayName("폼에 맞는 본문이면 접수하고 본문 없는 200을 돌려준다")
    void acceptsValidBody() {
      givenForm("titled-text", false);
      given(inquirySubmissionService.submitMember(any()))
          .willReturn(new InquirySubmissionResult(42L));

      MvcTestResult result =
          post(MEMBER_URI, "{\"title\":\" 제휴 제안 \",\"content\":\"내용\",\"extra\":\"\"}", true);

      assertThat(result).hasStatusOk();
      // 번호를 싣지 않는다 — 실으면 그 값의 유무가 곧 「이 요청이 실제로 저장됐는가」의 답이 된다.
      assertThat(result).body().isEmpty();

      // 앞뒤 공백은 검증 전에 걷힌다 — 저장값에 공백이 남으면 화면 정렬이 흔들린다.
      ArgumentCaptor<SubmitInquiryCommand> command =
          ArgumentCaptor.forClass(SubmitInquiryCommand.class);
      then(inquirySubmissionService).should().submitMember(command.capture());
      assertThat(command.getValue().content().title()).isEqualTo("제휴 제안");
      assertThat(command.getValue().userId()).isEqualTo(USER_ID);
    }

    @Test
    @DisplayName("토큰이 없으면 401이다")
    void rejectsWithoutToken() {
      assertThat(post(MEMBER_URI, "{\"title\":\"제목\",\"content\":\"내용\",\"extra\":\"\"}", false))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }

    @Test
    @DisplayName("필수 필드가 없으면 400이다")
    void rejectsMissingRequiredField() {
      givenForm("titled-text", false);

      assertBadRequest(post(MEMBER_URI, "{\"content\":\"내용\",\"extra\":\"\"}", true));
      then(inquirySubmissionService).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("길이 상한을 넘으면 400이다")
    void rejectsOverlongContent() {
      givenForm("titled-text", false);
      String content = "가".repeat(2001);

      assertBadRequest(
          post(
              MEMBER_URI,
              "{\"title\":\"제목\",\"content\":\"%s\",\"extra\":\"\"}".formatted(content),
              true));
    }

    @Test
    @DisplayName("폼 정의에 없는 필드가 오면 400이다")
    void rejectsFieldOutsideForm() {
      givenForm("titled-text", false);

      // 회원 경로에 회신 이메일 자리는 없다 — 회신처는 계정의 이메일 행이다.
      assertBadRequest(
          post(
              MEMBER_URI,
              "{\"title\":\"제목\",\"content\":\"내용\",\"replyEmail\":\"me@example.com\",\"extra\":\"\"}",
              true));

      // 회신 이메일 전용 가드가 아니라 «정의 밖 필드» 규칙 자체를 본다 — 전용 가드만 덮으면
      // 아무 이름이나 실어 보내는 본문이 통과해도 이 테스트는 초록이다(실측으로 그랬다).
      assertBadRequest(
          post(
              MEMBER_URI,
              "{\"title\":\"제목\",\"content\":\"내용\",\"nickname\":\"정의에 없는 필드\",\"extra\":\"\"}",
              true));
      then(inquirySubmissionService).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("어휘 밖 값이면 400이다")
    void rejectsValueOutsideVocabulary() {
      givenForm("guide-error-report", false);

      assertBadRequest(
          post(
              "/v1/inquiries/guide-error-report",
              """
              {"content":"내용","animeId":1,"seasonNumber":1,"episodeNumber":5,
               "reportType":"typo","extra":""}
              """,
              true));
    }

    @Test
    @DisplayName("받을 수 없는 카테고리면 400이다")
    void rejectsClosedCategory() {
      willThrow(new InvalidRequestException("접수할 수 없는 문의 카테고리입니다."))
          .given(inquiryCategoryService)
          .openFormType(any());

      assertBadRequest(
          post(MEMBER_URI, "{\"title\":\"제목\",\"content\":\"내용\",\"extra\":\"\"}", true));
    }
  }

  @Nested
  @DisplayName("허니팟")
  class Honeypot {

    @Test
    @DisplayName("값이 차 있으면 접수된 것처럼 200이고, 저장은 없고 경로·카테고리만 기록한다")
    void answersFilledHoneypotAsAccepted() {
      givenForm("titled-text", false);

      try (CapturedLogs logs = CapturedLogs.of(HoneypotResponseAdvice.class)) {
        // 접수된 요청과 한 글자도 다르지 않아야 한다 — 상태도 본문도 같다.
        assertThat(
                post(MEMBER_URI, "{\"title\":\"제목\",\"content\":\"내용\",\"extra\":\"bot\"}", true))
            .hasStatus(HttpStatus.OK)
            .body()
            .isEmpty();

        assertThat(logs.warnings())
            .singleElement()
            .asString()
            .contains("inquiry.honeypot.rejected", "category=partnership")
            .doesNotContain("내용");
      }
      then(inquirySubmissionService).shouldHaveNoInteractions();
    }

    /**
     * 걸린 요청이 다른 400 과 갈리면 안 된다 — 함정에 걸리면서 본문까지 형식에 어긋난 요청이 400 을 받으면, 그 차이가 곧 「이 칸만 비우면 된다」는 단서가
     * 된다.
     */
    @Test
    @DisplayName("값이 차 있으면 다른 칸이 형식에 어긋나도 200이다")
    void honeypotWinsOverFieldValidation() {
      givenForm("titled-text", false);

      assertThat(post(MEMBER_URI, "{\"title\":\"\",\"content\":\"\",\"extra\":\"bot\"}", true))
          .hasStatus(HttpStatus.OK);
      then(inquirySubmissionService).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("칸 자체가 없어도 400이다")
    void rejectsMissingHoneypot() {
      givenForm("titled-text", false);

      assertBadRequest(post(MEMBER_URI, "{\"title\":\"제목\",\"content\":\"내용\"}", true));
    }
  }

  @Nested
  @DisplayName("비회원 접수")
  class VisitorSubmission {

    @Test
    @DisplayName("회신 이메일이 필수인 카테고리에서 빠지면 400이다")
    void rejectsMissingReplyEmail() {
      givenForm("titled-text", true);

      assertBadRequest(
          post(VISITOR_URI, "{\"title\":\"제목\",\"content\":\"내용\",\"extra\":\"\"}", false));
      then(inquirySubmissionService).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("회신 이메일 형식이 아니면 400이다")
    void rejectsMalformedReplyEmail() {
      givenForm("titled-text", true);

      assertBadRequest(
          post(
              VISITOR_URI,
              "{\"title\":\"제목\",\"content\":\"내용\",\"replyEmail\":\"not-an-email\",\"extra\":\"\"}",
              false));
    }

    @Test
    @DisplayName("선택 카테고리에서 빈 문자열은 없는 것으로 본다")
    void treatsBlankReplyEmailAsAbsent() {
      givenForm("free-text", false);
      given(inquirySubmissionService.submitVisitor(any()))
          .willReturn(new InquirySubmissionResult(7L));

      assertThat(
              post(
                  "/v1/visitors/inquiries/other",
                  "{\"content\":\"내용\",\"replyEmail\":\"  \",\"extra\":\"\"}",
                  false))
          .hasStatusOk();

      ArgumentCaptor<SubmitInquiryCommand> command =
          ArgumentCaptor.forClass(SubmitInquiryCommand.class);
      then(inquirySubmissionService).should().submitVisitor(command.capture());
      assertThat(command.getValue().replyEmail()).isNull();
    }

    @Test
    @DisplayName("비회원에게 열리지 않은 카테고리면 400이다")
    void rejectsCategoryClosedToVisitors() {
      willThrow(new InvalidRequestException("접수할 수 없는 문의 카테고리입니다."))
          .given(inquiryCategoryService)
          .openFormType(any());

      assertBadRequest(
          post("/v1/visitors/inquiries/bug-report", "{\"content\":\"내용\",\"extra\":\"\"}", false));
    }
  }

  private void givenForm(String formType, boolean visitorEmailRequired) {
    given(inquiryCategoryService.openFormType(any()))
        .willReturn(new InquiryFormTypeResult(formType, visitorEmailRequired));
  }

  private MvcTestResult post(String uri, String body, boolean authenticated) {
    MockMvcTester.MockMvcRequestBuilder request =
        mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body);
    if (authenticated) {
      request = request.header(HEADER, String.valueOf(USER_ID));
    }
    return request.exchange();
  }

  private void assertBadRequest(MvcTestResult result) {
    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
  }
}
