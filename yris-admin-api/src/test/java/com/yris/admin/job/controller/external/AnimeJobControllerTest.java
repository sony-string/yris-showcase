package com.yris.admin.job.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.admin.job.dto.interdomain.command.LaunchJobCommand;
import com.yris.admin.job.dto.interdomain.result.RegisteredAnimeResult;
import com.yris.admin.job.exception.AnimeJobException;
import com.yris.admin.job.service.AnimeJobService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.math.BigDecimal;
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

/**
 * 목록·발주의 HTTP 경계 — <strong>계약 필드 이름이 그대로 나가는가</strong>.
 *
 * <p>service를 목으로 세운다. 여기서 보는 것은 판정이 아니라 그 판정이 나른 값이 계약이 정한 이름·형태로 직렬화되는가이고, 판정 자체는 통합 테스트가 실제 계약 뷰
 * 위에서 본다.
 *
 * <p>본문 형식 위반은 목으로 가리지 못한다 — 역직렬화가 service 앞에서 끝나므로, 그 경로의 상태코드·슬러그를 확인할 수 있는 자리가 이 슬라이스뿐이다.
 */
@WebMvcTest(AnimeJobController.class)
@Import(AdminSessionTestSupport.class)
class AnimeJobControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private AnimeJobService animeJobService;

  @Nested
  @DisplayName("등록 작품 목록")
  class Registered {

    @Test
    @DisplayName("행 값이 계약 필드 이름으로 실린다")
    void serializesRowsWithContractFieldNames() {
      given(animeJobService.listRegistered())
          .willReturn(
              List.of(
                  new RegisteredAnimeResult(
                      21L,
                      "원피스",
                      false,
                      List.of(),
                      true,
                      7,
                      new RegisteredAnimeResult.EpisodeRange(1, 12))));

      assertThat(get())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"animeId": 21, "displayTitle": "원피스", "isWithdrawn": false,
                          "incompleteReasons": [], "hasActiveJob": true,
                          "progressedThrough": 7, "requestedRange": {"start": 1, "end": 12}}]}
              """);
    }

    /** 화면이 기본값을 지어내지 않게 «없음»이 {@code null}로 나가야 한다 — 0이나 1로 접히면 온보딩 안내가 사라진다. */
    @Test
    @DisplayName("이력 없는 작품은 진행·누적 요청이 null로 나간다")
    void serializesAbsentHistoryAsNull() {
      given(animeJobService.listRegistered())
          .willReturn(
              List.of(
                  new RegisteredAnimeResult(
                      21L,
                      "21",
                      true,
                      List.of("wiki_entrypoint_missing", "block_selection_empty"),
                      false,
                      null,
                      null)));

      assertThat(get())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"animeId": 21, "isWithdrawn": true,
                          "incompleteReasons": ["wiki_entrypoint_missing",
                                                "block_selection_empty"],
                          "progressedThrough": null, "requestedRange": null}]}
              """);
    }

    @Test
    @DisplayName("등록 작품이 없으면 200 빈 목록이다")
    void serializesEmptyList() {
      given(animeJobService.listRegistered()).willReturn(List.of());

      assertThat(get()).hasStatusOk().bodyJson().isLenientlyEqualTo("{\"items\": []}");
    }

    private MvcTestResult get() {
      return mvc.get().uri("/v1/anime/registered").session(authenticatedSession()).exchange();
    }
  }

  @Nested
  @DisplayName("발주")
  class LaunchJob {

    /** 식별자를 응답에 싣는 규약의 명시 예외다 — 잡은 이 응답 뒤에 만들어지므로 실을 값이 없다. */
    @Test
    @DisplayName("접수되면 200 빈 바디다")
    void answersWithEmptyBody() {
      assertThat(post("{\"episodeRange\": {\"start\": 1, \"end\": 10}}"))
          .hasStatusOk()
          .bodyText()
          .isEmpty();
    }

    @Test
    @DisplayName("본문 항목과 세션 이름이 커맨드로 옮겨진다")
    void mapsRequestAndSessionToCommand() {
      String commandId = "1b4e28ba-2fa1-11d2-883f-0016d3cca427";

      assertThat(
              post(
                  """
                  {"jobType": "incremental", "episodeRange": {"start": 8, "end": 17}, "commandScope": ["%s"]}
                  """
                      .formatted(commandId)))
          .hasStatusOk();

      ArgumentCaptor<LaunchJobCommand> captor = ArgumentCaptor.forClass(LaunchJobCommand.class);
      then(animeJobService).should().launch(captor.capture());
      LaunchJobCommand command = captor.getValue();
      assertThat(command.animeId()).isEqualTo(21L);
      assertThat(command.jobType()).isEqualTo("incremental");
      assertThat(command.episodeRange().start()).isEqualByComparingTo(BigDecimal.valueOf(8));
      assertThat(command.episodeRange().end()).isEqualByComparingTo(BigDecimal.valueOf(17));
      assertThat(command.commandScope()).containsExactly(commandId);
      assertThat(command.requestedBy()).as("발주자 이름은 본문이 아니라 세션에서 온다").isEqualTo(ACCOUNT_ID);
    }

    /** 두 항목이 모두 선택이라 «아무것도 지정하지 않은 발주»가 정상 요청이다. */
    @Test
    @DisplayName("빈 본문도 정상 요청이다")
    void acceptsEmptyBody() {
      assertThat(post("{}")).hasStatusOk();

      ArgumentCaptor<LaunchJobCommand> captor = ArgumentCaptor.forClass(LaunchJobCommand.class);
      then(animeJobService).should().launch(captor.capture());
      assertThat(captor.getValue().jobType()).isNull();
      assertThat(captor.getValue().episodeRange()).isNull();
      assertThat(captor.getValue().commandScope()).isEmpty();
    }

    /** 역직렬화 실패는 회차 구간 슬러그가 아니라 본문 형식 슬러그다 — 값의 뜻을 읽기 전에 끝난 요청이다. */
    @Test
    @DisplayName("본문을 읽을 수 없으면 400 invalid-request이고 service를 부르지 않는다")
    void rejectsUnreadableBody() {
      assertThat(post("{\"episodeRange\": \"abc\"}"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");

      then(animeJobService).should(never()).launch(any());
    }

    @Test
    @DisplayName("경로 식별자가 정수가 아니면 400 invalid-request다")
    void rejectsNonNumericPathIdentifier() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/abc/jobs")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{}")
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    /** 슬러그가 곧 화면의 분기 기준이다 — 형태가 흔들리면 사유 표시가 통째로 사라진다. */
    @Test
    @DisplayName("거절 응답은 슬러그를 type에 실은 RFC 9457 형태다")
    void reportsRejectionAsProblemDetail() {
      willThrow(AnimeJobException.invalidEpisodeRange("episodeRange start 9 exceeds 8"))
          .given(animeJobService)
          .launch(any());

      assertThat(post("{\"episodeRange\": {\"start\": 9, \"end\": 18}}"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "invalid-episode-range", "title": "Bad Request", "status": 400,
               "detail": "episodeRange start 9 exceeds 8"}
              """);
    }

    @Test
    @DisplayName("부적격·활성 잡 거절은 409로 나간다")
    void reportsConflicts() {
      willThrow(AnimeJobException.animeIneligible("anime 21 is not eligible: withdrawn"))
          .given(animeJobService)
          .launch(any());

      assertThat(post("{}"))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("anime-ineligible");
    }

    @Test
    @DisplayName("등록 목록에 없는 작품은 404 not-found로 나간다")
    void reportsNotFound() {
      willThrow(AnimeJobException.notFound(21L)).given(animeJobService).launch(any());

      assertThat(post("{}"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }

    private MvcTestResult post(String body) {
      return mvc.post()
          .uri("/v1/anime/21/jobs")
          .session(authenticatedSession())
          .contentType(MediaType.APPLICATION_JSON)
          .content(body)
          .exchange();
    }
  }
}
