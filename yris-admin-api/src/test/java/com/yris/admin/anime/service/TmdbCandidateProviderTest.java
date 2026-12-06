package com.yris.admin.anime.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.Candidate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.match.MockRestRequestMatchers;
import org.springframework.web.client.RestClient;

/**
 * TMDB 응답을 후보로 옮기는 규칙.
 *
 * <p><strong>이 픽스처는 실호출로 확인하지 못했다</strong> — v4 토큰이 없어 {@code genre_ids}가 검색 결과에 실리는지가 공개 문서 기준
 * 가정으로 남아 있다(SPEC §3.4 · §7 작업 0). 실리지 않으면 <em>모든 후보가 실사로 표시된다</em>. 아래 «장르가 없으면 실사» 테스트가 그 가정을
 * 문면으로 박아, 첫 실호출에서 어긋남이 드러나면 고칠 자리를 한 곳으로 모은다.
 */
class TmdbCandidateProviderTest {

  private static final String SEARCH_RESPONSE =
      """
      {"results":[
        {"id":37854,"name":"원피스","first_air_date":"1999-10-20","genre_ids":[16,10759]},
        {"id":111110,"name":"원피스 실사판","first_air_date":"2023-08-31","genre_ids":[10759,18]},
        {"id":222220,"name":"미방영작","first_air_date":"","genre_ids":[16]}
      ]}
      """;

  private MockRestServiceServer tmdb;
  private TmdbCandidateProvider provider;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder().baseUrl("https://api.themoviedb.org");
    tmdb = MockRestServiceServer.bindTo(builder).build();
    provider = new TmdbCandidateProvider(builder.build());
  }

  @Test
  @DisplayName("후보 필드를 옮기고, 회차 수는 비운다 — 검색 결과에 그 값이 없다")
  void mapsCandidates() {
    expectSearch();

    List<Candidate> candidates = provider.search("원피스");

    assertThat(candidates).hasSize(3);
    assertThat(candidates.getFirst())
        .satisfies(
            candidate -> {
              assertThat(candidate.providerId()).isEqualTo(37_854);
              assertThat(candidate.title()).isEqualTo("원피스");
              assertThat(candidate.year()).isEqualTo(1999);
              assertThat(candidate.format()).isEqualTo("TV");
              assertThat(candidate.episodeCount())
                  .as("회차 수를 채우려면 후보마다 상세 조회가 한 번 더 붙는다 — 비교에 필요한 값이 아니다")
                  .isNull();
            });
  }

  /**
   * TMDB는 애니메이션을 <strong>장르로</strong> 표시할 뿐 매체 종류로 나누지 않는다 — «실사인가»는 그 코드의 부재로만 판정된다.
   *
   * <p>이 판정이 필요한 이유는 검색 결과에 실사판이 섞여 오기 때문이다. 화면이 그것을 구분하지 못하면 실사판 식별자로 등록해 파이프라인이 엉뚱한 회차를 수집한다.
   */
  @Test
  @DisplayName("애니메이션 장르(16)가 없으면 실사로 표시한다")
  void marksNonAnimationAsLiveAction() {
    expectSearch();

    List<Candidate> candidates = provider.search("원피스");

    assertThat(candidates.getFirst().isLiveAction()).isFalse();
    assertThat(candidates.get(1).isLiveAction()).isTrue();
  }

  @Test
  @DisplayName("방영일이 비면 연도도 비운다")
  void leavesYearAbsentWhenFirstAirDateIsBlank() {
    expectSearch();

    assertThat(provider.search("원피스").get(2).year()).isNull();
  }

  @Test
  @DisplayName("한국어 결과를 요청한다 — 어드민이 한국어 제목으로 비교한다")
  void asksForKoreanTitles() {
    expectSearch();

    provider.search("원피스");

    tmdb.verify();
  }

  /** 토큰이 없거나 틀리면 401이 온다 — 그 실패도 호출자가 그 블록만 접는 대상이다(기동은 막지 않는다). */
  @Test
  @DisplayName("인증 실패도 예외로 올린다 — 블록 격리는 호출자 몫이다")
  void propagatesAuthenticationFailure() {
    tmdb.expect(requestTo(org.hamcrest.Matchers.containsString("/3/search/tv")))
        .andRespond(withUnauthorizedRequest());

    assertThatThrownBy(() -> provider.search("원피스")).isInstanceOf(RuntimeException.class);
  }

  @Test
  @DisplayName("포스터 목록 — tv/{id}를 이미지 덧붙여 한 번 부르고, 대표 포스터와 포스터를 TMDB 순서 그대로 옮긴다")
  void fetchesPosters() {
    tmdb.expect(requestTo(org.hamcrest.Matchers.containsString("/3/tv/37854")))
        .andExpect(queryParam("language", "ko-KR"))
        .andExpect(queryParam("append_to_response", "images"))
        .andExpect(queryParam("include_image_language", "null"))
        .andRespond(
            withSuccess(
                """
                {"poster_path":"/b.jpg","images":{"posters":[
                  {"file_path":"/a.jpg","width":1000,"height":1500,"iso_639_1":"ko"},
                  {"file_path":"/b.jpg","width":2000,"height":3000,"iso_639_1":null},
                  {"width":1,"height":1,"iso_639_1":null}
                ]}}
                """,
                MediaType.APPLICATION_JSON));

    TmdbCandidateProvider.Posters posters = provider.fetchPosters(37_854);

    tmdb.verify();
    assertThat(posters.posterPath()).isEqualTo("/b.jpg");
    assertThat(posters.images())
        .as("file_path가 없는 항목은 건너뛴다 — 거르기·순서는 부르는 쪽 몫이라 그 밖에는 손대지 않는다")
        .containsExactly(
            new TmdbCandidateProvider.PosterImage("/a.jpg", 1000, 1500, "ko"),
            new TmdbCandidateProvider.PosterImage("/b.jpg", 2000, 3000, null));
  }

  @Test
  @DisplayName("제목 불러오기 — 한국어 이름이 영어 이름과 다르면 한국어 이름을 낸다")
  void fetchesKoreanTitle() {
    expectName("ko-KR", "진격의 거인");
    expectName("en-US", "Attack on Titan");

    assertThat(provider.fetchKoreanTitle(1429)).isEqualTo("진격의 거인");
  }

  /** TMDB는 한국어 번역이 없으면 원 언어 이름으로 채운다 — 영어와 같으면 미번역으로 본다(파이프라인 수집 규칙과 같다). */
  @Test
  @DisplayName("제목 불러오기 — 한국어 이름이 영어 이름과 같으면 미번역이라 null")
  void treatsSameNameAsUntranslated() {
    expectName("ko-KR", "Cyberpunk: Edgerunners");
    expectName("en-US", "Cyberpunk: Edgerunners");

    assertThat(provider.fetchKoreanTitle(105248)).isNull();
  }

  @Test
  @DisplayName("제목 불러오기 — 보이지 않는 서식 문자와 끝 공백을 걷고 비교한다")
  void stripsInvisibleCharactersBeforeComparing() {
    expectName("ko-KR", "Attack on Titan\u200b ");
    expectName("en-US", "Attack on Titan");

    assertThat(provider.fetchKoreanTitle(1429)).isNull();
  }

  /** 영어와 대조하지 못한 이름은 다른 언어 이름일 수 있다 — 곧바로 사람이 넣은 값으로 저장되므로 싣지 않는다. */
  @Test
  @DisplayName("제목 불러오기 — 영어 요청만 실패해도 전체를 실패로 올린다")
  void failsWhenEnglishRequestFails() {
    expectName("ko-KR", "진격의 거인");
    tmdb.expect(requestTo(org.hamcrest.Matchers.containsString("language=en-US")))
        .andRespond(withServerError());

    assertThatThrownBy(() -> provider.fetchKoreanTitle(1429)).isInstanceOf(RuntimeException.class);
  }

  @Test
  @DisplayName("제목 불러오기 — 없는 시리즈(404)는 실패다")
  void failsOnUnknownSeries() {
    tmdb.expect(requestTo(org.hamcrest.Matchers.containsString("/3/tv/9999999")))
        .andRespond(withResourceNotFound());

    assertThatThrownBy(() -> provider.fetchKoreanTitle(9_999_999))
        .isInstanceOf(RuntimeException.class);
  }

  private void expectName(String language, String name) {
    tmdb.expect(requestTo(org.hamcrest.Matchers.containsString("language=" + language)))
        .andRespond(
            withSuccess("{\"id\":1,\"name\":\"%s\"}".formatted(name), MediaType.APPLICATION_JSON));
  }

  private void expectSearch() {
    tmdb.expect(
            MockRestRequestMatchers.requestToUriTemplate(
                "https://api.themoviedb.org/3/search/tv?query={q}&language=ko-KR", "원피스"))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(withSuccess(SEARCH_RESPONSE, MediaType.APPLICATION_JSON));
  }
}
