package com.yris.core.inquiry;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.InquiryIntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 비회원 접수의 한도 — 누가 세어지고, 언제 다시 열리고, 어디에는 걸리지 않는가.
 *
 * <p>충전 주기를 밀리초로 줄여 쓴다. 운영 값(5분)으로는 「충전되면 다시 통과한다」를 확인할 방법이 기다림뿐이고, 이 테스트가 보는 것은 주기의 길이가 아니라 충전이
 * 실제로 일어나는가다.
 */
@TestPropertySource(
    properties = {
      "yris.rate-limit.rules[0].name=visitor-inquiry",
      "yris.rate-limit.rules[0].path=/v1/visitors/inquiries/*",
      "yris.rate-limit.rules[0].methods[0]=POST",
      "yris.rate-limit.rules[0].key=ip",
      "yris.rate-limit.rules[0].burst=3",
      // 운영 설정과 같다 — 막힌 응답이 통과한 응답과 같아야 한다.
      "yris.rate-limit.rules[0].silent=true",
      "yris.rate-limit.rules[0].refill.tokens=1",
      "yris.rate-limit.rules[0].refill.period=400ms",
      // 목록을 통째로 덮어쓰므로 비회원 발급이 기동 때 요구하는 경로 없는 규칙 둘을 함께 둔다.
      "yris.rate-limit.rules[1].name=guest-create",
      "yris.rate-limit.rules[1].key=ip",
      "yris.rate-limit.rules[1].burst=10",
      "yris.rate-limit.rules[1].refill.tokens=10",
      "yris.rate-limit.rules[1].refill.period=1h",
      "yris.rate-limit.rules[2].name=guest-reissue",
      "yris.rate-limit.rules[2].key=ip",
      "yris.rate-limit.rules[2].burst=60",
      "yris.rate-limit.rules[2].refill.tokens=60",
      "yris.rate-limit.rules[2].refill.period=1m"
    })
class InquiryRateLimitIntegrationTest extends InquiryIntegrationTestSupport {

  private static final String BODY = "{\"content\":\"내용\",\"extra\":\"\"}";

  @Nested
  @DisplayName("비회원 접수")
  class VisitorSubmission {

    /**
     * 막힌 응답이 통과한 응답과 <b>구분되지 않아야</b> 한다.
     *
     * <p>「요청이 너무 많다」고 알려 주면 그 응답이 곧 한도의 존재와 위치를 알려 주는 신호가 되고, 응답을 견줘 보면 어느 요청이 실제로 저장됐는지까지 가려낼 수
     * 있다. 그래서 상태·본문뿐 아니라 {@code Retry-After} 같은 헤더도 붙으면 안 된다.
     */
    @Test
    @DisplayName("버스트를 넘긴 요청은 통과한 요청과 같은 응답을 받고, 저장만 되지 않는다")
    void blocksBeyondBurstWithoutTellingCaller() {
      MvcTestResult passed = null;
      for (int attempt = 0; attempt < 3; attempt++) {
        passed = submitAsVisitor("other", BODY, "203.0.113.30");
        assertThat(passed).hasStatusOk();
      }

      MvcTestResult blocked = submitAsVisitor("other", BODY, "203.0.113.30");

      assertThat(blocked).hasStatusOk();
      assertThat(bodyOf(blocked)).isEqualTo(bodyOf(passed));
      assertThat(blocked.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNull();
      assertThat(blocked.getResponse().getContentType())
          .isEqualTo(passed.getResponse().getContentType());
      assertThat(inquiryRows()).hasSize(3);
    }

    /**
     * 막은 응답은 디스패처 앞의 필터가 직접 쓴다. CORS 를 MVC 매핑으로만 걸면 그 응답에는 헤더가 붙지 않고, 브라우저는 상태도 본문도 화면에 넘겨주지 않는다 —
     * 통과한 요청은 완료 화면으로 가는데 막힌 요청만 네트워크 오류로 끝나 <b>둘이 갈린다</b>. 배포 뒤에야, 그것도 오류로 보이지 않는 형태로 드러난다.
     */
    @Test
    @DisplayName("막은 응답에도 CORS 헤더가 실린다 — 통과한 응답과 갈리면 안 된다")
    void carriesCorsHeadersOnRateLimitedResponse() {
      for (int attempt = 0; attempt < 3; attempt++) {
        submitAsVisitor("other", BODY, "203.0.113.35");
      }

      MvcTestResult blocked =
          mvc.post()
              .uri("/v1/visitors/inquiries/{slug}", "other")
              .header("X-Forwarded-For", "203.0.113.35")
              .header(HttpHeaders.ORIGIN, "http://localhost:5173")
              .contentType(MediaType.APPLICATION_JSON)
              .content(BODY)
              .exchange();

      assertThat(blocked).hasStatusOk();
      assertThat(blocked.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
          .isEqualTo("http://localhost:5173");
      assertThat(blocked.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS))
          .isEqualTo("true");
    }

    @Test
    @DisplayName("충전 주기가 지나면 다시 통과한다")
    void refillsOverTime() throws InterruptedException {
      for (int attempt = 0; attempt < 3; attempt++) {
        submitAsVisitor("other", BODY, "203.0.113.31");
      }
      // 막혔는지는 응답으로 알 수 없다 — 행 수로 본다.
      submitAsVisitor("other", BODY, "203.0.113.31");
      assertThat(inquiryRows()).hasSize(3);

      Thread.sleep(500);

      submitAsVisitor("other", BODY, "203.0.113.31");
      assertThat(inquiryRows()).hasSize(4);
    }

    @Test
    @DisplayName("호출자가 다르면 서로의 한도에 영향을 주지 않는다")
    void countsCallersSeparately() {
      for (int attempt = 0; attempt < 3; attempt++) {
        submitAsVisitor("other", BODY, "203.0.113.32");
      }
      submitAsVisitor("other", BODY, "203.0.113.32");
      assertThat(inquiryRows()).hasSize(3);

      // 다른 호출자의 요청은 실제로 저장된다 — 응답이 같으므로 행으로 본다.
      submitAsVisitor("other", BODY, "198.51.100.9");
      assertThat(inquiryRows()).hasSize(4);
    }
  }

  @Nested
  @DisplayName("한도를 걸지 않는 경로")
  class Unlimited {

    @Test
    @DisplayName("회원 접수와 조회는 연속 호출해도 막히지 않는다")
    void leavesMemberAndReadPathsOpen() {
      String accessToken = memberAccessToken();

      for (int attempt = 0; attempt < 20; attempt++) {
        assertThat(
                submitAsMember(
                    "anime-request",
                    "{\"requestedAnimeTitle\":\"원피스\",\"extra\":\"\"}",
                    accessToken))
            .hasStatusOk();
        assertThat(mvc.get().uri("/v1/visitors/inquiry-categories").param("lang", "ko"))
            .hasStatusOk();
      }

      assertThat(inquiryRows()).hasSize(20);
    }
  }
}
