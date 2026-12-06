package com.yris.admin.anime.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.Candidate;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.Conflict;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.ProviderBlock;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeTitlesResult;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeTitlesResult.TitleBlock;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.ExternalAnimeCandidateService;
import com.yris.admin.anime.service.ExternalAnimeTitleService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 후보 조회의 HTTP 경계 — 블록 구조가 그대로 나가는가.
 *
 * <p>공급자 장애는 <strong>실패 응답이 아니라 블록 상태</strong>다. 그 구분이 응답 형태에서 사라지면 화면은 «한쪽만 죽었다»를 그릴 수 없다.
 */
@WebMvcTest(ExternalAnimeCandidateController.class)
@Import(AdminSessionTestSupport.class)
class ExternalAnimeCandidateControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private ExternalAnimeCandidateService externalAnimeCandidateService;

  @MockitoBean private ExternalAnimeTitleService externalAnimeTitleService;

  @Test
  @DisplayName("공급자별 블록과 후보 필드가 그대로 나간다")
  void returnsProviderBlocks() {
    given(externalAnimeCandidateService.search(any()))
        .willReturn(
            new ExternalAnimeCandidatesResult(
                ProviderBlock.ok(
                    List.of(new Candidate(21, "ONE PIECE", 1999, "TV", null, false, null))),
                ProviderBlock.ok(
                    List.of(
                        new Candidate(37_854, "원피스", 1999, "TV", null, true, new Conflict(7L))))));

    assertThat(search("One Piece"))
        .hasStatusOk()
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"anilist": {"status": "ok",
                         "candidates": [{"providerId": 21, "title": "ONE PIECE", "year": 1999,
                                         "format": "TV", "episodeCount": null,
                                         "isLiveAction": false, "conflict": null}]},
             "tmdb":    {"status": "ok",
                         "candidates": [{"providerId": 37854, "isLiveAction": true,
                                         "conflict": {"animeId": 7}}]}}
            """);
  }

  /** 한쪽 장애가 요청 전체를 실패시키지 않는다 — 살아 있는 쪽 후보는 그대로 쓸 수 있어야 한다(PRD NFR-1). */
  @Test
  @DisplayName("한쪽이 failed여도 200이고 다른 블록은 그대로다")
  void keepsSuccessStatusWhenOneProviderFails() {
    given(externalAnimeCandidateService.search(any()))
        .willReturn(
            new ExternalAnimeCandidatesResult(
                ProviderBlock.ok(
                    List.of(new Candidate(21, "ONE PIECE", 1999, "TV", null, false, null))),
                ProviderBlock.failed()));

    assertThat(search("One Piece"))
        .hasStatusOk()
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"anilist": {"status": "ok"},
             "tmdb":    {"status": "failed", "candidates": []}}
            """);
  }

  /**
   * 빈 검색어의 슬러그가 계약대로 나가는가.
   *
   * <p>파라미터를 {@code required = true}로 선언하면 부재를 Spring이 4xx로 처리하고 {@code GlobalExceptionHandler}가 그
   * {@code type}을 {@code invalid-request}로 덮는다 — 이 테스트가 그 회귀를 잡는다.
   */
  @Test
  @DisplayName("검색어가 아예 없어도 missing-required-field로 나간다")
  void reportsMissingQueryWithCatalogSlug() {
    willThrow(AnimeException.missingRequiredField("query"))
        .given(externalAnimeCandidateService)
        .search(any());

    assertThat(
            mvc.get()
                .uri("/v1/external-anime-candidates")
                .session(authenticatedSession())
                .exchange())
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .isLenientlyEqualTo("{\"type\": \"missing-required-field\", \"detail\": \"query\"}");
  }

  @Test
  @DisplayName("세션이 없으면 인터셉터가 401로 막고 service를 부르지 않는다")
  void rejectsUnauthenticatedRequest() {
    assertThat(mvc.get().uri("/v1/external-anime-candidates?query=One+Piece").exchange())
        .hasStatus(HttpStatus.UNAUTHORIZED);

    then(externalAnimeCandidateService).should(never()).search(any());
  }

  private MvcTestResult search(String query) {
    return mvc.get()
        .uri("/v1/external-anime-candidates?query={query}", query)
        .session(authenticatedSession())
        .exchange();
  }

  @Test
  @DisplayName("제목 불러오기 — 블록별 status와 값, 안 보낸 쪽은 null로 나간다")
  void serializesTitles() {
    given(externalAnimeTitleService.fetch(any()))
        .willReturn(new ExternalAnimeTitlesResult(TitleBlock.failed(), TitleBlock.ok("진격의 거인")));

    assertThat(
            mvc.get()
                .uri("/v1/external-anime-titles?anilistMediaId=16498&tmdbSeriesId=1429")
                .session(authenticatedSession())
                .exchange())
        .hasStatusOk()
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"anilist": {"status": "failed", "titleEn": null},
             "tmdb": {"status": "ok", "titleKo": "진격의 거인"}}
            """);
  }
}
