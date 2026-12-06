package com.yris.admin.dashboard.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import com.yris.admin.dashboard.dto.interdomain.query.AnimeListQuery;
import com.yris.admin.dashboard.dto.interdomain.query.AnimeSearchQuery;
import com.yris.admin.dashboard.dto.interdomain.result.AnimeSearchResult;
import com.yris.admin.dashboard.dto.interdomain.result.AnimeWorkspacePageResult;
import com.yris.admin.dashboard.exception.DashboardException;
import com.yris.admin.dashboard.service.DashboardService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 목록·검색의 HTTP 경계 — <strong>계약 필드 이름이 그대로 나가는가</strong>.
 *
 * <p>판정은 목으로 가리지 않는다. 여기서 보는 것은 판정이 나른 값의 직렬화이고, 판정 자체는 통합 테스트가 실제 계약 뷰 위에서 본다.
 *
 * <p>파라미터가 <strong>손대지 않은 채</strong> service까지 가는지도 함께 본다 — 컨트롤러가 문자열을 미리 해석하면 형식 위반의 거절 종류가 카탈로그 밖
 * 값으로 덮인다.
 */
@WebMvcTest({DashboardController.class, AnimeWorkspaceController.class})
@Import(AdminSessionTestSupport.class)
class AnimeWorkspaceControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private DashboardService dashboardService;

  @Nested
  @DisplayName("목록")
  class ListAnime {

    @Test
    @DisplayName("행 값과 페이징 메타가 계약 필드 이름으로 실린다")
    void serializesRowsWithContractFieldNames() {
      given(dashboardService.listAnime(any()))
          .willReturn(
              new AnimeWorkspacePageResult(
                  List.of(
                      new AnimeWorkspacePageResult.Row(
                          21L,
                          "원피스",
                          "running",
                          8,
                          new AnimeWorkspacePageResult.EpisodeRange(1, 12),
                          30,
                          false,
                          List.of(
                              new AnimeWorkspacePageResult.EpisodeSeason(1, 24, 24, 23, 1),
                              new AnimeWorkspacePageResult.EpisodeSeason(2, 23, 6, 0, 0)),
                          new AnimeWorkspacePageResult.LastReview(
                              "김민우", Instant.parse("2026-10-22T12:40:00Z")))),
                  1,
                  10,
                  17));

      assertThat(list("/v1/anime"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"animeId": 21, "displayTitle": "원피스", "latestJobStatus": "running",
                          "jobCount": 8, "requestedRange": {"start": 1, "end": 12},
                          "pendingReviewViewCount": 30, "isWithdrawn": false,
                          "episodeSeasons": [
                            {"season": 1, "registeredCount": 24, "generatedCount": 24,
                             "publishedCount": 23, "hiddenCount": 1},
                            {"season": 2, "registeredCount": 23, "generatedCount": 6,
                             "publishedCount": 0, "hiddenCount": 0}],
                          "lastReview": {"actorName": "김민우",
                                         "occurredAt": "2026-10-22T12:40:00Z"}}],
               "page": 1, "size": 10, "totalCount": 17}
              """);
    }

    /** «없음»이 0이나 빈 문자열로 접히면 «한 번도 안 돌린 작품»을 화면이 알아볼 수 없다. */
    @Test
    @DisplayName("이력 없는 작품은 상태·구간·마지막 검수가 null, 회차 수가 빈 배열로 나간다")
    void serializesAbsentHistoryAsNull() {
      given(dashboardService.listAnime(any()))
          .willReturn(
              new AnimeWorkspacePageResult(
                  List.of(
                      new AnimeWorkspacePageResult.Row(
                          21L, "21", null, 0, null, 0, true, List.of(), null)),
                  1,
                  10,
                  1));

      assertThat(list("/v1/anime"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"animeId": 21, "latestJobStatus": null, "jobCount": 0,
                          "requestedRange": null, "pendingReviewViewCount": 0,
                          "isWithdrawn": true, "episodeSeasons": [], "lastReview": null}]}
              """);
    }

    @Test
    @DisplayName("페이지·크기 파라미터가 해석 없이 그대로 넘어간다")
    void passesRawParameters() {
      given(dashboardService.listAnime(any()))
          .willReturn(new AnimeWorkspacePageResult(List.of(), 1, 10, 0));

      assertThat(list("/v1/anime?page=abc&size=20")).hasStatusOk();

      ArgumentCaptor<AnimeListQuery> captor = ArgumentCaptor.forClass(AnimeListQuery.class);
      then(dashboardService).should().listAnime(captor.capture());
      assertThat(captor.getValue().page()).isEqualTo("abc");
      assertThat(captor.getValue().size()).isEqualTo("20");
    }
  }

  @Nested
  @DisplayName("검색")
  class Search {

    /** 큐레이션이 같은 엔드포인트를 쓰므로 노출 여부가 대시보드 응답에도 함께 실린다. */
    @Test
    @DisplayName("제안 행에 공개 여부와 커버 URL이 계약 이름으로 실린다")
    void serializesSuggestionsWithExposureFlag() {
      given(dashboardService.search(any()))
          .willReturn(
              new AnimeSearchResult(
                  List.of(
                      new AnimeSearchResult.Item(
                          23L, "스파이 패밀리", false, "https://asset.test/cover/23/cover.a.img"),
                      new AnimeSearchResult.Item(21L, "원피스", true, null))));

      assertThat(search("spy"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"animeId": 23, "displayTitle": "스파이 패밀리", "isOpened": false,
                          "coverUrl": "https://asset.test/cover/23/cover.a.img"},
                         {"animeId": 21, "displayTitle": "원피스", "isOpened": true,
                          "coverUrl": null}]}
              """);
    }

    @Test
    @DisplayName("매치가 없으면 200 빈 배열이다")
    void serializesEmptySuggestions() {
      given(dashboardService.search(any())).willReturn(new AnimeSearchResult(List.of()));

      assertThat(search("없는제목")).hasStatusOk().bodyJson().isLenientlyEqualTo("{\"items\": []}");
    }

    @Test
    @DisplayName("검색어가 해석 없이 그대로 넘어간다")
    void passesRawQuery() {
      given(dashboardService.search(any())).willReturn(new AnimeSearchResult(List.of()));

      assertThat(search("  spy  ")).hasStatusOk();

      ArgumentCaptor<AnimeSearchQuery> captor = ArgumentCaptor.forClass(AnimeSearchQuery.class);
      then(dashboardService).should().search(captor.capture());
      assertThat(captor.getValue().text()).isEqualTo("  spy  ");
    }
  }

  /** 슬러그가 곧 화면의 분기 기준이다 — 형태가 흔들리면 사유 표시가 통째로 사라진다. */
  @Test
  @DisplayName("거절 응답은 슬러그를 type에 실은 RFC 9457 형태다")
  void reportsRejectionAsProblemDetail() {
    willThrow(DashboardException.invalidQuery("page must be a positive integer, but was '0'"))
        .given(dashboardService)
        .listAnime(any());

    assertThat(list("/v1/anime?page=0"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"type": "invalid-query", "title": "Bad Request", "status": 400,
             "detail": "page must be a positive integer, but was '0'"}
            """);
  }

  private MvcTestResult list(String uri) {
    return mvc.get().uri(uri).session(authenticatedSession()).exchange();
  }

  private MvcTestResult search(String query) {
    return mvc.get()
        .uri("/v1/anime/search")
        .param("query", query)
        .session(authenticatedSession())
        .exchange();
  }
}
