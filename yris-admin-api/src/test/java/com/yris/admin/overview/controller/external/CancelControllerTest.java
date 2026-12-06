package com.yris.admin.overview.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import com.yris.admin.overview.dto.interdomain.command.CancelJobCommand;
import com.yris.admin.overview.dto.interdomain.command.CancelReviewCommand;
import com.yris.admin.overview.dto.interdomain.result.JobCancelResult;
import com.yris.admin.overview.service.AnimeOverviewService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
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

/**
 * 취소 두 엔드포인트의 HTTP 경계 — 요청이 커맨드로, 결과가 계약 필드 이름으로 옮겨지는가.
 *
 * <p>service를 목으로 세운다. 판정(종단·소화·부재)은 통합 테스트가 실제 계약 함수 위에서 보고, 여기서는 <strong>행위자 이름이 본문이 아니라 세션에서
 * 오는가</strong>와 «본문 없음 = 사유 없음»이 형식 오류로 새지 않는가를 본다.
 */
@WebMvcTest({JobCancelController.class, CommandCancelController.class})
@Import(AdminSessionTestSupport.class)
class CancelControllerTest {

  private static final String JOB_ID = "6ba7b810-9dad-11d1-80b4-00c04fd430c8";
  private static final String COMMAND_ID = "1b4e28ba-2fa1-11d2-883f-0016d3cca427";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private AnimeOverviewService animeOverviewService;

  @Nested
  @DisplayName("잡 취소")
  class JobCancel {

    @Test
    @DisplayName("접수 스탬프가 계약 필드 이름으로 실리고, 행위자는 세션에서 온다")
    void serializesStampAndTakesActorFromSession() {
      given(animeOverviewService.cancelJob(new CancelJobCommand(JOB_ID, "급한 중단", ACCOUNT_ID)))
          .willReturn(new JobCancelResult(Instant.parse("2026-08-21T05:10:00Z"), ACCOUNT_ID));

      assertThat(post("/v1/jobs/" + JOB_ID + "/cancel", "{\"reason\": \"급한 중단\"}"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"cancelRequestedAt": "2026-08-21T05:10:00Z", "cancelRequestedBy": "%s"}
              """
                  .formatted(ACCOUNT_ID));
    }

    /** 사유가 선택이라 «본문 없는 취소»가 정상 요청이다 — 형식 오류로 새면 급한 중단이 막힌다. */
    @Test
    @DisplayName("본문 없는 요청은 사유 null 커맨드로 내려간다")
    void mapsMissingBodyToNullReason() {
      given(animeOverviewService.cancelJob(new CancelJobCommand(JOB_ID, null, ACCOUNT_ID)))
          .willReturn(new JobCancelResult(Instant.parse("2026-08-21T05:10:00Z"), ACCOUNT_ID));

      assertThat(post("/v1/jobs/" + JOB_ID + "/cancel", null)).hasStatusOk();

      ArgumentCaptor<CancelJobCommand> captor = ArgumentCaptor.forClass(CancelJobCommand.class);
      then(animeOverviewService).should().cancelJob(captor.capture());
      assertThat(captor.getValue().reason()).isNull();
      assertThat(captor.getValue().actorName()).as("행위자는 본문이 아니라 세션에서 온다").isEqualTo(ACCOUNT_ID);
    }
  }

  @Nested
  @DisplayName("명령 취소")
  class CommandCancel {

    @Test
    @DisplayName("성공은 빈 바디 200이고, 사유·행위자가 커맨드로 옮겨진다")
    void answersWithEmptyBodyAndMapsCommand() {
      assertThat(post("/v1/commands/" + COMMAND_ID + "/cancel", "{\"reason\": \"오판정 회수\"}"))
          .hasStatusOk()
          .bodyText()
          .isEmpty();

      ArgumentCaptor<CancelReviewCommand> captor =
          ArgumentCaptor.forClass(CancelReviewCommand.class);
      then(animeOverviewService).should().cancelReviewCommand(captor.capture());
      assertThat(captor.getValue().commandId()).isEqualTo(COMMAND_ID);
      assertThat(captor.getValue().reason()).isEqualTo("오판정 회수");
      assertThat(captor.getValue().actorName()).as("행위자는 본문이 아니라 세션에서 온다").isEqualTo(ACCOUNT_ID);
    }

    /** 사유 필수 판정은 service 몫이다 — 본문 부재가 형식 오류로 새면 카탈로그 슬러그가 사라진다. */
    @Test
    @DisplayName("본문 없는 요청도 형식 오류가 아니라 사유 null 커맨드로 내려간다")
    void mapsMissingBodyToNullReason() {
      assertThat(post("/v1/commands/" + COMMAND_ID + "/cancel", null)).hasStatusOk();

      ArgumentCaptor<CancelReviewCommand> captor =
          ArgumentCaptor.forClass(CancelReviewCommand.class);
      then(animeOverviewService).should().cancelReviewCommand(captor.capture());
      assertThat(captor.getValue().reason()).isNull();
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
}
