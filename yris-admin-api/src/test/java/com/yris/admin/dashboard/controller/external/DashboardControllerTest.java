package com.yris.admin.dashboard.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import com.yris.admin.dashboard.dto.interdomain.result.DashboardSummaryResult;
import com.yris.admin.dashboard.service.DashboardService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 요약 타일의 HTTP 경계 — <strong>계약 필드 이름이 그대로 나가는가</strong>.
 *
 * <p>service를 목으로 세운다. 여기서 보는 것은 집계가 아니라 그 값이 계약이 정한 이름·형태로 직렬화되는가이고, 집계 자체는 통합 테스트가 실제 계약 뷰 위에서
 * 본다.
 */
@WebMvcTest({DashboardController.class, AnimeWorkspaceController.class})
@Import(AdminSessionTestSupport.class)
class DashboardControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private DashboardService dashboardService;

  @Test
  @DisplayName("네 수치가 계약 필드 이름으로 한 응답에 실린다")
  void serializesFourTilesWithContractFieldNames() {
    given(dashboardService.summary()).willReturn(new DashboardSummaryResult(7, 1, 1, 80));

    assertThat(get())
        .hasStatusOk()
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"animeCount": 7, "runningAnimeCount": 1, "failedAnimeCount": 1,
             "pendingReviewViewCount": 80}
            """);
  }

  /** 빈 응답이 아니라 «전부 0»이다 — 화면이 타일 자리를 비우지 않고 0을 그린다. */
  @Test
  @DisplayName("등록 작품이 없으면 네 수치가 0으로 나간다")
  void serializesZeroTiles() {
    given(dashboardService.summary()).willReturn(new DashboardSummaryResult(0, 0, 0, 0));

    assertThat(get())
        .hasStatusOk()
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"animeCount": 0, "runningAnimeCount": 0, "failedAnimeCount": 0,
             "pendingReviewViewCount": 0}
            """);
  }

  private MvcTestResult get() {
    return mvc.get().uri("/v1/dashboard/summary").session(authenticatedSession()).exchange();
  }
}
