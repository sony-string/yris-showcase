package com.yris.cowatch.catalog.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.catalog.dto.interdomain.query.CowatchTitleSearchQuery;
import com.yris.cowatch.catalog.dto.interdomain.result.CowatchTitlePageResult;
import com.yris.cowatch.catalog.service.CowatchTitleNotFoundException;
import com.yris.cowatch.catalog.service.CowatchTitleQueryService;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 작품 REST 경계 — 요청 형식, 응답 모양, 오류 매핑. 표시 이름의 {@code #n}은 {@code
 * yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md} 케이스 표 번호다.
 */
@WebMvcTest(controllers = CowatchTitleController.class)
class CowatchTitleControllerTest {

  private static final CowatchTitlePageResult EMPTY_PAGE =
      new CowatchTitlePageResult(List.of(), 1, 20, 0);

  @Autowired private MockMvcTester mvc;
  @MockitoBean private CowatchTitleQueryService queryService;

  @Nested
  @DisplayName("상세")
  class Detail {

    @Test
    @DisplayName("작품 조회 결과에서 포스터 키 둘(목록용·배너용)을 뺀 계약 모양으로 준다")
    void returnsContractShape() {
      when(queryService.detail(12))
          .thenReturn(
              new SupportedTitle(
                  12,
                  3L,
                  new AnimeTitle("장송의 프리렌", null),
                  "cover-key",
                  "banner-key",
                  List.of(
                      new Season(
                          1,
                          List.of(
                              new Episode(
                                  529,
                                  4131L,
                                  29,
                                  "81700029",
                                  "https://www.netflix.com/watch/81700029",
                                  "OK",
                                  1_680))))));

      assertThat(mvc.get().uri("/v1/cowatch/titles/12"))
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"cowatchTitleId": 12, "animeId": 3,
               "title": {"ko": "장송의 프리렌", "en": null},
               "seasons": [{"number": 1, "episodes": [{
                 "cowatchEpisodeId": 529, "episodeId": 4131, "number": 29,
                 "netflixVideoId": "81700029",
                 "netflixUrl": "https://www.netflix.com/watch/81700029",
                 "urlStatus": "OK", "runtimeSec": 1680,
                 "links": [{"provider": "NETFLIX", "videoId": "81700029",
                   "url": "https://www.netflix.com/watch/81700029", "runtimeSec": 1680,
                   "openingSec": null, "recapSec": null}]}]}]}
              """);
    }

    @ParameterizedTest(name = "#33 ID {0}")
    @ValueSource(strings = {"404", "0", "-1"})
    @DisplayName("#33 — 없는 ID·1보다 작은 ID는 404 cowatch-title-not-found다")
    void notFound(String id) {
      when(queryService.detail(Long.parseLong(id))).thenThrow(new CowatchTitleNotFoundException());

      assertThat(mvc.get().uri("/v1/cowatch/titles/" + id))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("cowatch-title-not-found");
    }

    @ParameterizedTest(name = "#33 경로 \"{0}\"")
    @ValueSource(strings = {"abc", "1.5", "99999999999999999999"})
    @DisplayName("#33 — 경로 값이 정수가 아니면 400 invalid-request이고 조회하지 않는다")
    void nonIntegerPath(String id) {
      assertThat(mvc.get().uri("/v1/cowatch/titles/" + id))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      verifyNoInteractions(queryService);
    }

    @Test
    @DisplayName("#37 — 404 본문의 type·title·detail은 입력값 없는 고정 문구다")
    void notFoundBody() {
      when(queryService.detail(98765)).thenThrow(new CowatchTitleNotFoundException());

      var body = assertThat(mvc.get().uri("/v1/cowatch/titles/98765")).bodyJson();
      body.extractingPath("$.type").isEqualTo("cowatch-title-not-found");
      body.extractingPath("$.status").isEqualTo(404);
      body.extractingPath("$.title").isEqualTo("같이보기 작품을 찾을 수 없습니다");
      body.extractingPath("$.detail").isEqualTo("공개된 같이보기 작품이 아닙니다");
    }

    @Test
    @DisplayName("#36 — DB 읽기가 실패하면 5xx다")
    void databaseFailure() {
      when(queryService.detail(7)).thenThrow(new DataAccessResourceFailureException("down"));

      assertThat(mvc.get().uri("/v1/cowatch/titles/7"))
          .hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
          .body()
          .asString()
          .doesNotContain("down");
    }
  }

  @Nested
  @DisplayName("목록")
  class ListPage {

    @Test
    @DisplayName("한 쪽을 계약 모양으로 준다")
    void returnsContractShape() {
      when(queryService.search(new CowatchTitleSearchQuery(null, 1)))
          .thenReturn(
              new CowatchTitlePageResult(
                  List.of(
                      new CowatchTitlePageResult.Item(
                          31,
                          null,
                          new AnimeTitle("귀환자의 마법은 특별해야 합니다", null),
                          "https://asset.test/cowatch/titles/31/cover.jpg")),
                  1,
                  20,
                  1));

      assertThat(mvc.get().uri("/v1/cowatch/titles"))
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"items": [{"cowatchTitleId": 31, "animeId": null,
                          "title": {"ko": "귀환자의 마법은 특별해야 합니다", "en": null},
                          "coverAssetUrl": "https://asset.test/cowatch/titles/31/cover.jpg"}],
               "page": 1, "size": 20, "total": 1}
              """);
    }

    @ParameterizedTest(name = "#50 page=\"{0}\"")
    @ValueSource(strings = {"0", "-1", "abc", "1.5"})
    @DisplayName("#50 — page가 1 이상 정수가 아니면 400 invalid-request다")
    void invalidPage(String page) {
      assertThat(mvc.get().uri("/v1/cowatch/titles?page={page}", page))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      verifyNoInteractions(queryService);
    }

    @Test
    @DisplayName("#50 — page가 빈 값이면 1쪽이다")
    void emptyPageIsFirst() {
      when(queryService.search(any())).thenReturn(EMPTY_PAGE);

      assertThat(mvc.get().uri("/v1/cowatch/titles?page=")).hasStatusOk();
      verify(queryService).search(new CowatchTitleSearchQuery(null, 1));
    }

    @Test
    @DisplayName("#51 — size와 모르는 파라미터는 무시한다")
    void ignoresSizeAndUnknown() {
      when(queryService.search(any())).thenReturn(EMPTY_PAGE);

      assertThat(mvc.get().uri("/v1/cowatch/titles?size=50&foo=1&page=2"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.size")
          .isEqualTo(20);
      verify(queryService).search(new CowatchTitleSearchQuery(null, 2));
    }

    @Test
    @DisplayName("#52 — 앞뒤 공백을 뺀 검색어가 101자면 400 invalid-request다")
    void queryTooLong() {
      assertThat(mvc.get().uri("/v1/cowatch/titles?query={q}", " " + "가".repeat(101) + " "))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      verifyNoInteractions(queryService);
    }

    @Test
    @DisplayName("#52 — 100자에 앞뒤 공백이 붙으면 공백을 뺀 검색어로 조회한다")
    void queryAtLimit() {
      when(queryService.search(any())).thenReturn(EMPTY_PAGE);
      String query = "가".repeat(100);

      assertThat(mvc.get().uri("/v1/cowatch/titles?query={q}", "  " + query + "  ")).hasStatusOk();
      verify(queryService).search(new CowatchTitleSearchQuery(query, 1));
    }

    @Test
    @DisplayName("#52 — 길이는 코드 포인트로 센다(보조 평면 글자 100개는 통과)")
    void queryCountsCodePoints() {
      when(queryService.search(any())).thenReturn(EMPTY_PAGE);
      String query = "😀".repeat(100);

      assertThat(mvc.get().uri("/v1/cowatch/titles?query={q}", query)).hasStatusOk();
      verify(queryService).search(new CowatchTitleSearchQuery(query, 1));
    }

    @Test
    @DisplayName("공백뿐인 검색어는 검색하지 않는다")
    void blankQueryIsNone() {
      when(queryService.search(any())).thenReturn(EMPTY_PAGE);

      assertThat(mvc.get().uri("/v1/cowatch/titles?query={q}", "   ")).hasStatusOk();
      verify(queryService).search(new CowatchTitleSearchQuery(null, 1));
    }
  }
}
