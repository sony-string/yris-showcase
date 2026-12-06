package com.yris.admin.noticesnackbar.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.noticesnackbar.dto.interdomain.command.ChangeNoticeSnackbarEnabledCommand;
import com.yris.admin.noticesnackbar.dto.interdomain.command.SaveNoticeSnackbarCommand;
import com.yris.admin.noticesnackbar.dto.interdomain.result.NoticeSnackbarResult;
import com.yris.admin.noticesnackbar.exception.NoticeSnackbarException;
import com.yris.admin.noticesnackbar.service.NoticeSnackbarService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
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
 * 공지 스낵바 엔드포인트의 HTTP 경계(core-web #237) — 응답 모양, 본문 원문을 그대로 넘기는가, 행위자가 세션에서 오는가, 실패가 어떤 슬러그로 나가는가.
 * DB에 무엇이 쓰이는지는 통합 테스트({@code NoticeSnackbarIT})가 본다.
 */
@WebMvcTest(NoticeSnackbarController.class)
@Import(AdminSessionTestSupport.class)
class NoticeSnackbarControllerTest {

  private static final String PATH = "/v1/notice-snackbar";
  private static final NoticeSnackbarResult RESULT =
      new NoticeSnackbarResult(
          true,
          "설문에 참여해 주세요",
          "https://forms.gle/example",
          Instant.parse("2026-11-16T12:00:00Z"),
          Instant.parse("2026-11-16T12:05:00.123456Z"));
  private static final String RESULT_JSON =
      """
      {"enabled":true,"message":"설문에 참여해 주세요","url":"https://forms.gle/example",
       "contentUpdatedAt":"2026-11-16T12:00:00Z","updatedAt":"2026-11-16T12:05:00.123456Z"}
      """;

  @Autowired private MockMvcTester mvc;

  @MockitoBean private NoticeSnackbarService noticeSnackbarService;

  @Test
  @DisplayName("조회 — {enabled, message, url, contentUpdatedAt, updatedAt}만 싣고 시각은 ISO-8601 UTC다")
  void rendersConfig() {
    given(noticeSnackbarService.get()).willReturn(RESULT);

    assertThat(mvc.get().uri(PATH).session(authenticatedSession()).exchange())
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo(RESULT_JSON);
  }

  @Test
  @DisplayName("문구·주소 저장 — 본문 원문을 그대로 넘기고 행위자는 세션에서 온다, 응답은 조회와 같은 모양")
  void savePassesRawBodyAndSessionActor() {
    given(noticeSnackbarService.save(any())).willReturn(RESULT);

    assertThat(
            put(
                PATH,
                """
                {"message":"  설문에 참여해 주세요 ","url":"https://forms.gle/example","enabled":false,
                 "actorName":"admin-evil"}
                """))
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo(RESULT_JSON);

    ArgumentCaptor<SaveNoticeSnackbarCommand> captor =
        ArgumentCaptor.forClass(SaveNoticeSnackbarCommand.class);
    then(noticeSnackbarService).should().save(captor.capture());
    assertThat(captor.getValue().message().stringValue()).isEqualTo("  설문에 참여해 주세요 ");
    assertThat(captor.getValue().url().stringValue()).isEqualTo("https://forms.gle/example");
    assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
  }

  @Test
  @DisplayName("스위치 저장 — 원문 노드를 그대로 넘기고 행위자는 세션에서 온다")
  void changeEnabledPassesRawBody() {
    given(noticeSnackbarService.changeEnabled(any())).willReturn(RESULT);

    assertThat(put(PATH + "/enabled", "{\"enabled\":true}"))
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo(RESULT_JSON);

    ArgumentCaptor<ChangeNoticeSnackbarEnabledCommand> captor =
        ArgumentCaptor.forClass(ChangeNoticeSnackbarEnabledCommand.class);
    then(noticeSnackbarService).should().changeEnabled(captor.capture());
    assertThat(captor.getValue().enabled().isBoolean()).isTrue();
    assertThat(captor.getValue().enabled().asBoolean()).isTrue();
    assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
  }

  @Test
  @DisplayName("빠진 칸은 null로 넘긴다 — 판정은 service 몫이다")
  void passesMissingValuesAsNull() {
    given(noticeSnackbarService.save(any())).willReturn(RESULT);
    given(noticeSnackbarService.changeEnabled(any())).willReturn(RESULT);

    assertThat(put(PATH, "{}")).hasStatusOk();
    assertThat(put(PATH + "/enabled", "{}")).hasStatusOk();

    ArgumentCaptor<SaveNoticeSnackbarCommand> save =
        ArgumentCaptor.forClass(SaveNoticeSnackbarCommand.class);
    then(noticeSnackbarService).should().save(save.capture());
    assertThat(save.getValue().message()).isNull();
    assertThat(save.getValue().url()).isNull();
    ArgumentCaptor<ChangeNoticeSnackbarEnabledCommand> enabled =
        ArgumentCaptor.forClass(ChangeNoticeSnackbarEnabledCommand.class);
    then(noticeSnackbarService).should().changeEnabled(enabled.capture());
    assertThat(enabled.getValue().enabled()).isNull();
  }

  @Test
  @DisplayName("형식 위반은 400 invalid-request이고 field가 어긴 칸이다")
  void mapsInvalidRequest() {
    willThrow(
            NoticeSnackbarException.invalidRequest(
                "url", "must be an absolute http:// or https:// address"))
        .given(noticeSnackbarService)
        .save(any());

    MvcTestResult result = put(PATH, "{\"message\":\"m\",\"url\":\"forms.gle\"}");

    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    assertThat(result).bodyJson().extractingPath("$.field").isEqualTo("url");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.detail")
        .isEqualTo("url must be an absolute http:// or https:// address");
  }

  @Test
  @DisplayName("빈 내용으로 켜기는 409 notice-snackbar-empty다")
  void mapsEmptyConflict() {
    willThrow(NoticeSnackbarException.empty()).given(noticeSnackbarService).changeEnabled(any());

    assertThat(put(PATH + "/enabled", "{\"enabled\":true}"))
        .hasStatus(HttpStatus.CONFLICT)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("notice-snackbar-empty");
  }

  @Test
  @DisplayName("깨진 JSON이면 400 invalid-request, service 0회")
  void rejectsUnreadableBody() {
    for (String path : List.of(PATH, PATH + "/enabled")) {
      assertThat(put(path, "{\"message\":"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
    verifyNoInteractions(noticeSnackbarService);
  }

  @Test
  @DisplayName("세션이 없으면 조회·두 저장 모두 401 unauthenticated, service 0회")
  void requiresSession() {
    MvcTestResult get = mvc.get().uri(PATH).exchange();
    MvcTestResult save =
        mvc.put()
            .uri(PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"message\":\"m\",\"url\":\"https://a.b\"}")
            .exchange();
    MvcTestResult enabled =
        mvc.put()
            .uri(PATH + "/enabled")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false}")
            .exchange();

    for (MvcTestResult result : List.of(get, save, enabled)) {
      assertThat(result)
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }
    verifyNoInteractions(noticeSnackbarService);
  }

  private MvcTestResult put(String path, String body) {
    return mvc.put()
        .uri(path)
        .session(authenticatedSession())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }
}
