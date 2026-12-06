package com.yris.core.inquiry.controller.external;

import static com.yris.core.progress.AuthenticatedRequestConfig.HEADER;
import static com.yris.core.progress.AuthenticatedRequestConfig.USER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.core.inquiry.dto.interdomain.query.InquiryCategoryListQuery;
import com.yris.core.inquiry.dto.interdomain.query.InquiryFormQuery;
import com.yris.core.inquiry.dto.interdomain.result.InquiryCategoryResult;
import com.yris.core.inquiry.dto.interdomain.result.InquiryFormResult;
import com.yris.core.inquiry.exception.InquiryCategoryNotFoundException;
import com.yris.core.inquiry.service.InquiryCategoryService;
import com.yris.core.progress.AuthenticatedRequestConfig;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 조회 경계의 판정 셋 — 인증 게이트, 표시 언어 검증, 찾을 수 없는 카테고리의 응답 동일성.
 *
 * <p>목록 내용·폼 구성은 서비스 몫이라 여기서 보지 않는다. 여기서 고정하는 것은 «어떤 요청이 컨트롤러를 통과하는가»다.
 */
@WebMvcTest({InquiryCategoryController.class, VisitorInquiryCategoryController.class})
@Import(AuthenticatedRequestConfig.class)
class InquiryCategoryControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private InquiryCategoryService inquiryCategoryService;

  @Nested
  @DisplayName("인증 게이트")
  class Authentication {

    @Test
    @DisplayName("회원 경로는 토큰이 없으면 401이다")
    void rejectsMemberPathWithoutToken() {
      assertThat(mvc.get().uri("/v1/inquiry-categories").param("lang", "ko"))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }

    @Test
    @DisplayName("비회원 경로는 토큰 없이 200이다")
    void allowsVisitorPathWithoutToken() {
      given(inquiryCategoryService.list(any())).willReturn(List.of(category()));

      assertThat(mvc.get().uri("/v1/visitors/inquiry-categories").param("lang", "ko"))
          .hasStatusOk();
    }
  }

  @Nested
  @DisplayName("표시 언어")
  class Language {

    @Test
    @DisplayName("lang이 없으면 400 invalid-request다")
    void rejectsMissingLanguage() {
      assertThat(mvc.get().uri("/v1/inquiry-categories").header(HEADER, String.valueOf(USER_ID)))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    @Test
    @DisplayName("지원하지 않는 언어도 400이다")
    void rejectsUnsupportedLanguage() {
      assertThat(mvc.get().uri("/v1/visitors/inquiry-categories").param("lang", "jp"))
          .hasStatus(HttpStatus.BAD_REQUEST);
    }
  }

  @Nested
  @DisplayName("목록·폼 응답")
  class Responses {

    @Test
    @DisplayName("목록 항목은 slug·라벨·안내·순서 네 필드다")
    void listItemCarriesFourFields() {
      given(inquiryCategoryService.list(any())).willReturn(List.of(category()));

      MvcTestResult result =
          mvc.get()
              .uri("/v1/inquiry-categories")
              .param("lang", "ko")
              .header(HEADER, String.valueOf(USER_ID))
              .exchange();

      assertThat(result).hasStatusOk();
      // 네 키뿐이다 — 개방 여부를 싣지 않는다(모든 창구가 두 경로에 다 열려 있어 가릴 것이 없다).
      assertThat(result).bodyJson().extractingPath("$.categories[0]").asMap().hasSize(4);
      assertThat(result).bodyJson().extractingPath("$.categories[0].slug").isEqualTo("other");
    }

    @Test
    @DisplayName("폼 필드는 값이 없어도 다섯 키를 모두 싣는다")
    void formFieldAlwaysCarriesFiveKeys() {
      given(inquiryCategoryService.formDefinition(any()))
          .willReturn(
              new InquiryFormResult(
                  "other",
                  List.of(new InquiryFormResult.Field("content", "textarea", true, 2000, null))));

      MvcTestResult result =
          mvc.get()
              .uri("/v1/visitors/inquiry-categories/other/form")
              .param("lang", "ko")
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.fields[0]").asMap().hasSize(5);
      assertThat(result).bodyJson().extractingPath("$.fields[0].options").isNull();
    }
  }

  @Nested
  @DisplayName("경로 표시")
  class PathMarking {

    // 목록의 내용은 경로에 달렸다(회원 전용 창구는 비회원 목록에서 빠진다). 그 경로를 아는 곳은
    // 컨트롤러뿐이므로, 조회에 표시해 넘기는지를 여기서 고정한다.
    @Test
    @DisplayName("두 경로가 목록 조회에 각자를 표시해 넘긴다")
    void marksPathOnListQuery() {
      given(inquiryCategoryService.list(any())).willReturn(List.of(category()));

      mvc.get()
          .uri("/v1/inquiry-categories")
          .param("lang", "ko")
          .header(HEADER, String.valueOf(USER_ID))
          .exchange();
      mvc.get().uri("/v1/visitors/inquiry-categories").param("lang", "ko").exchange();

      ArgumentCaptor<InquiryCategoryListQuery> query =
          ArgumentCaptor.forClass(InquiryCategoryListQuery.class);
      verify(inquiryCategoryService, times(2)).list(query.capture());
      assertThat(query.getAllValues())
          .extracting(InquiryCategoryListQuery::visitorPath)
          .containsExactly(false, true);
    }

    @Test
    @DisplayName("두 경로가 폼 조회에도 각자를 표시해 넘긴다")
    void marksPathOnFormQuery() {
      given(inquiryCategoryService.formDefinition(any()))
          .willReturn(new InquiryFormResult("other", List.of()));

      mvc.get()
          .uri("/v1/inquiry-categories/other/form")
          .param("lang", "ko")
          .header(HEADER, String.valueOf(USER_ID))
          .exchange();
      mvc.get().uri("/v1/visitors/inquiry-categories/other/form").param("lang", "ko").exchange();

      ArgumentCaptor<InquiryFormQuery> query = ArgumentCaptor.forClass(InquiryFormQuery.class);
      verify(inquiryCategoryService, times(2)).formDefinition(query.capture());
      assertThat(query.getAllValues())
          .extracting(InquiryFormQuery::visitorPath)
          .containsExactly(false, true);
    }
  }

  @Nested
  @DisplayName("찾을 수 없는 카테고리")
  class NotFound {

    @Test
    @DisplayName("숨긴 slug와 없는 slug의 응답이 상태·본문까지 같다")
    void masksHiddenAndUnknownIdentically() {
      willThrow(new InquiryCategoryNotFoundException())
          .given(inquiryCategoryService)
          .formDefinition(any());

      MvcTestResult hidden = form("/v1/inquiry-categories/bug-report/form");
      MvcTestResult unknown = form("/v1/inquiry-categories/ghost/form");

      assertThat(hidden).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(hidden)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("inquiry-category-not-found");
      assertThat(unknown.getResponse().getStatus()).isEqualTo(hidden.getResponse().getStatus());
      // instance 는 요청 경로를 되비추는 값이라 두 응답이 같을 수 없고, 요청자가 이미 아는 정보다 —
      // 숨김·부재를 가르는 신호가 되는 것은 나머지(type·title·detail)이므로 그쪽만 대조한다.
      assertThat(bodyWithoutInstance(unknown)).isEqualTo(bodyWithoutInstance(hidden));
    }

    // 회원 전용 창구를 비회원이 주소로 직접 불렀을 때다 — 숨김·부재와 같은 응답이라 그 창구가
    // 있다는 사실이 응답으로 읽히지 않는다.
    @Test
    @DisplayName("회원 전용 카테고리도 비회원에게는 같은 404다")
    void masksMemberOnlyCategoryFromVisitors() {
      willThrow(new InquiryCategoryNotFoundException())
          .given(inquiryCategoryService)
          .formDefinition(any());

      assertThat(
              mvc.get()
                  .uri("/v1/visitors/inquiry-categories/guide-error-report/form")
                  .param("lang", "ko"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("inquiry-category-not-found");
    }

    private MvcTestResult form(String uri) {
      return mvc.get()
          .uri(uri)
          .param("lang", "ko")
          .header(HEADER, String.valueOf(USER_ID))
          .exchange();
    }
  }

  private static InquiryCategoryResult category() {
    return new InquiryCategoryResult("other", "기타", "그 밖의 문의", 6);
  }

  private static String bodyWithoutInstance(MvcTestResult result) {
    return bodyOf(result).replaceAll("\"instance\":\"[^\"]*\",?", "");
  }

  private static String bodyOf(MvcTestResult result) {
    try {
      result.getResponse().setCharacterEncoding("UTF-8");
      return result.getResponse().getContentAsString();
    } catch (java.io.UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }
}
