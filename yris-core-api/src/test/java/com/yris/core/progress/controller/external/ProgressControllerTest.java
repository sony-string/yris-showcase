package com.yris.core.progress.controller.external;

import static com.yris.core.progress.AuthenticatedRequestConfig.HEADER;
import static com.yris.core.progress.AuthenticatedRequestConfig.USER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.times;

import com.yris.core.progress.AuthenticatedRequestConfig;
import com.yris.core.progress.dto.interdomain.command.DeclareProgressCommand;
import com.yris.core.progress.service.ProgressService;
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
 * 진행도 선언의 웹 경계 — 형식 검증과 204 계약이 요점이다(케이스 6·7).
 *
 * <p>저장 모델이 누적 이벤트로 바뀌어도 <b>와이어 계약은 그대로</b>다(2026-07-25 개정) — 재선언이 행을 하나 더 쌓든 덮든, 이 계층에서 보이는 것은 "매번
 * 204·본문 없음"뿐이다.
 */
@WebMvcTest(ProgressController.class)
@Import(AuthenticatedRequestConfig.class)
class ProgressControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private ProgressService progressService;

  @Nested
  @DisplayName("정상 선언")
  class Success {

    @Test
    @DisplayName("본문 없이 204를 주고 명령을 그대로 넘긴다")
    void returnsNoContent() {
      assertThat(declare(10L, "{\"season\":2,\"episode\":5}")).hasStatus(HttpStatus.NO_CONTENT);

      // 저장 값을 돌려주지 않는 것이 계약이다(FR-6 — 가이드 화면에 진행도 표시가 없다).
      then(progressService).should().declare(new DeclareProgressCommand(USER_ID, 10L, 2, 5));
    }

    @Test
    @DisplayName("같은 회차를 다시 선언해도 204이고 매번 그대로 위임한다")
    void repeatsWithoutIdempotencyKey() {
      assertThat(declare(10L, "{\"season\":2,\"episode\":5}")).hasStatus(HttpStatus.NO_CONTENT);
      assertThat(declare(10L, "{\"season\":2,\"episode\":5}")).hasStatus(HttpStatus.NO_CONTENT);

      // 멱등키를 두지 않는다 — 이벤트가 쌓이든 말든 응답은 같고, 중복 흡수는 서비스 아래의 몫이다(§3.2).
      then(progressService)
          .should(times(2))
          .declare(new DeclareProgressCommand(USER_ID, 10L, 2, 5));
    }
  }

  @Nested
  @DisplayName("형식 위반")
  class InvalidRequest {

    @Test
    @DisplayName("시즌이 없으면 400 invalid-request로 거부한다")
    void rejectsMissingSeason() {
      assertBadRequest(declare(10L, "{\"episode\":5}"));
    }

    @Test
    @DisplayName("회차가 0 이하면 400 invalid-request로 거부한다")
    void rejectsNonPositiveEpisode() {
      assertBadRequest(declare(10L, "{\"season\":1,\"episode\":0}"));
    }

    @Test
    @DisplayName("작품 id가 수치가 아니면 400 invalid-request로 거부한다")
    void rejectsNonNumericAnimeId() {
      assertBadRequest(
          mvc.put()
              .uri("/v1/users/me/progress/{animeId}", "not-a-number")
              .header(HEADER, String.valueOf(USER_ID))
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"season\":1,\"episode\":1}")
              .exchange());
    }

    @Test
    @DisplayName("형식 위반이면 선언을 시작조차 하지 않는다")
    void doesNotReachService() {
      declare(10L, "{\"season\":1,\"episode\":0}");

      then(progressService).should(times(0)).declare(any());
    }
  }

  @Nested
  @DisplayName("미인증")
  class Unauthenticated {

    @Test
    @DisplayName("인증 없이 오면 401 unauthenticated로 끝난다")
    void rejectsWithoutAuthentication() {
      assertThat(
              mvc.put()
                  .uri("/v1/users/me/progress/{animeId}", 10L)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"season\":1,\"episode\":1}"))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }
  }

  private MvcTestResult declare(long animeId, String body) {
    return mvc.put()
        .uri("/v1/users/me/progress/{animeId}", animeId)
        .header(HEADER, String.valueOf(USER_ID))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private void assertBadRequest(MvcTestResult result) {
    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
  }
}
