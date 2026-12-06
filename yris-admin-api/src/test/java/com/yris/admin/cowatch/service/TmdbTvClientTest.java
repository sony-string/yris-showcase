package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withTooManyRequests;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.TmdbTvClient.SearchItem;
import com.yris.admin.cowatch.service.TmdbTvClient.Show;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * TMDB 호출 모양과 실패 접기, 빈 이름 해석(SPEC §4 케이스 13·16·31·163, 영화·배경 165·167·169·170·174·181·182, 에피소드 그룹
 * 194, §6.1).
 *
 * <p>응답 픽스처의 {@code append_to_response} 모양은 공개 문서 기준이다 — 토큰이 있는 로컬에서 실제 응답과 같은지 한 번 확인한다(검증 V5).
 * 영화({@code search/movie}·{@code movie/{id}})·배경({@code images}) 모양도 같다(검증 V7).
 */
class TmdbTvClientTest {

  private MockRestServiceServer tmdb;
  private TmdbTvClient client;
  private ExecutorService executor;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder().baseUrl("https://api.themoviedb.org");
    tmdb = MockRestServiceServer.bindTo(builder).build();
    executor = Executors.newVirtualThreadPerTaskExecutor();
    client = new TmdbTvClient(builder.build(), new ProviderCallRunner(executor));
  }

  @AfterEach
  void tearDown() {
    executor.close();
  }

  @Test
  @DisplayName("케이스 31 — 시즌 21개: tv/{id}를 ko-KR·en-US 각 2번(시즌 20개씩 붙여 받기), 시즌 0은 부르지 않는다")
  void appendsSeasonsTwentyAtATime() {
    String first = seasons(1, 20);
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/tv/37854")))
        .andExpect(queryParam("language", "ko-KR"))
        .andExpect(queryParam("append_to_response", first))
        .andRespond(json(show("원피스", 21, 1, 20)));
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/tv/37854")))
        .andExpect(queryParam("language", "ko-KR"))
        .andExpect(queryParam("append_to_response", "season/21"))
        .andRespond(json(show("원피스", 21, 21, 21)));
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/tv/37854")))
        .andExpect(queryParam("language", "en-US"))
        .andExpect(queryParam("append_to_response", first))
        .andRespond(json(show("One Piece", 21, 1, 20)));
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/tv/37854")))
        .andExpect(queryParam("language", "en-US"))
        .andExpect(queryParam("append_to_response", "season/21"))
        .andRespond(json(show("One Piece", 21, 21, 21)));

    Show show = client.fetchShow(37_854L, deadline());

    tmdb.verify();
    assertThat(show.episodes()).hasSize(42);
    assertThat(show.specialsCount()).isEqualTo(3);
    assertThat(show.nameKo()).isEqualTo("원피스");
    assertThat(show.nameEn()).isEqualTo("One Piece");
    assertThat(show.episodes().getFirst())
        .satisfies(
            episode -> {
              assertThat(episode.seasonNumber()).isEqualTo(1);
              assertThat(episode.titleKo()).isEqualTo("원피스 1-1");
              assertThat(episode.titleEn()).isEqualTo("One Piece 1-1");
              assertThat(episode.airDate()).isEqualTo(LocalDate.of(2020, 1, 1));
              assertThat(episode.runtimeMin()).isEqualTo(24);
            });
    assertThat(show.episodes().getLast().seasonNumber()).isEqualTo(21);
  }

  @Test
  @DisplayName("시즌이 20개 이하면 언어마다 한 번, 빈 방영일·분은 null")
  void singleRequestPerLanguage() {
    tmdb.expect(requestTo(containsString("/3/tv/209867")))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(
            json(
                """
                {"name":"장송의 프리렌","original_name":"葬送のフリーレン","original_language":"ja",
                 "seasons":[{"season_number":0,"episode_count":26},{"season_number":1,"episode_count":2}],
                 "season/1":{"episodes":[
                   {"episode_number":1,"name":"모험의 끝","air_date":"2023-09-29","runtime":26},
                   {"episode_number":2,"name":"","air_date":"","runtime":null}]}}
                """));
    tmdb.expect(requestTo(containsString("/3/tv/209867")))
        .andExpect(queryParam("language", "en-US"))
        .andExpect(queryParam("append_to_response", "season/1"))
        .andRespond(
            json(
                """
                {"name":"Frieren: Beyond Journey's End",
                 "season/1":{"episodes":[{"episode_number":1,"name":"The Journey's End"},
                                         {"episode_number":2,"name":"Ep 2"}]}}
                """));

    Show show = client.fetchShow(209_867L, deadline());

    tmdb.verify();
    assertThat(show.specialsCount()).isEqualTo(26);
    assertThat(show.originalLanguage()).isEqualTo("ja");
    assertThat(show.episodes().get(1).titleKo()).isNull();
    assertThat(show.episodes().get(1).airDate()).isNull();
    assertThat(show.episodes().get(1).runtimeMin()).isNull();
    assertThat(show.episodes().get(0).titleEn()).isEqualTo("The Journey's End");
  }

  @Test
  @DisplayName("TMDB 404는 not-found로 낸다 — 흐름이 미리보기·추가는 404, 다시 받기는 502로 가른다")
  void reportsMissingTitle() {
    tmdb.expect(requestTo(containsString("/3/tv/1"))).andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertCode(() -> client.fetchShow(1L, deadline()), ErrorCode.NOT_FOUND);
  }

  @Test
  @DisplayName("케이스 16 — 401·429·5xx는 502 tmdb-unavailable")
  void foldsFailures() {
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/search/tv")))
        .andRespond(withUnauthorizedRequest());
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/search/tv")))
        .andRespond(withTooManyRequests());
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/search/tv")))
        .andRespond(withServerError());

    for (int attempt = 0; attempt < 3; attempt++) {
      assertCode(
          () -> client.searchByName(TitleKind.TV, "프리렌", deadline()), ErrorCode.TMDB_UNAVAILABLE);
    }
    tmdb.verify();
  }

  @Test
  @DisplayName("케이스 16 — 2.5초 호출 상한을 넘기면 502 tmdb-unavailable(마감 504가 아니다)")
  void foldsCallLimit() {
    tmdb.expect(requestTo(containsString("/3/search/tv")))
        .andRespond(
            request -> {
              try {
                Thread.sleep(3_000);
              } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
              }
              return withSuccess("{\"results\":[]}", MediaType.APPLICATION_JSON)
                  .createResponse(request);
            });

    assertCode(
        () -> client.searchByName(TitleKind.TV, "프리렌", deadline()), ErrorCode.TMDB_UNAVAILABLE);
  }

  @Test
  @DisplayName("케이스 13 — 없는 이름은 빈 결과, 없는 ID 숫자는 비어 있다(오류 아님)")
  void emptyResults() {
    tmdb.expect(requestTo(containsString("/3/search/tv")))
        .andExpect(method(HttpMethod.GET))
        .andExpect(queryParam("include_adult", "false"))
        .andExpect(queryParam("language", "ko-KR"))
        .andExpect(queryParam("page", "1"))
        .andRespond(json("{\"results\":[]}"));
    tmdb.expect(requestTo(containsString("/3/tv/99999999")))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertThat(client.searchByName(TitleKind.TV, "없는작품", deadline())).isEmpty();
    assertThat(client.findById(TitleKind.TV, 99_999_999L, deadline())).isEmpty();
  }

  @Test
  @DisplayName("검색 결과의 poster_path를 옮긴다 — 없거나 빈 값은 null (티어리스트 포스터 후보)")
  void mapsPosterPaths() {
    tmdb.expect(requestTo(containsString("/3/search/movie")))
        .andRespond(
            json(
                """
                {"results":[{"id":12429,"title":"벼랑 위의 포뇨","poster_path":"/ponyo.jpg"},
                            {"id":1,"title":"포스터 없음","poster_path":null},
                            {"id":2,"title":"빈 포스터","poster_path":""}]}
                """));

    assertThat(client.searchByName(TitleKind.MOVIE, "ponyo", deadline()))
        .extracting(SearchItem::posterPath)
        .containsExactly("/ponyo.jpg", null, null);
  }

  @Test
  @DisplayName("검색 결과를 옮긴다 — 빈 첫 방영일은 null")
  void mapsSearchItems() {
    tmdb.expect(requestTo(containsString("/3/search/tv")))
        .andRespond(
            json(
                """
                {"results":[{"id":209867,"name":"장송의 프리렌","original_name":"葬送のフリーレン","first_air_date":"2023-09-29"},
                            {"id":1,"name":"미정","original_name":"未定","first_air_date":""}]}
                """));

    List<SearchItem> items = client.searchByName(TitleKind.TV, "프리렌", deadline());

    assertThat(items)
        .containsExactly(
            new SearchItem(209_867L, TitleKind.TV, "장송의 프리렌", "葬送のフリーレン", "2023-09-29", 0),
            new SearchItem(1L, TitleKind.TV, "미정", "未定", null, 0));
  }

  @Test
  @DisplayName("케이스 163 — 후보 이름의 빈 값: 공백뿐인 name·빈 문자열 original_name은 null로 옮긴다(채우기는 흐름이 한다)")
  void mapsBlankSearchNamesToNull() {
    tmdb.expect(requestTo(containsString("/3/search/tv")))
        .andRespond(
            json(
                """
                {"results":[{"id":209867,"name":"  ","original_name":"葬送のフリーレン"},
                            {"id":209868,"name":"장송의 프리렌","original_name":""},
                            {"id":209869,"name":"","original_name":" "}]}
                """));
    tmdb.expect(requestTo(containsString("/3/tv/209867")))
        .andRespond(json("{\"id\":209867,\"name\":\" \",\"original_name\":\"\"}"));

    assertThat(client.searchByName(TitleKind.TV, "프리렌", deadline()))
        .containsExactly(
            new SearchItem(209_867L, TitleKind.TV, null, "葬送のフリーレン", null, 0),
            new SearchItem(209_868L, TitleKind.TV, "장송의 프리렌", null, null, 0),
            new SearchItem(209_869L, TitleKind.TV, null, null, null, 0));
    assertThat(client.findById(TitleKind.TV, 209_867L, deadline()))
        .contains(new SearchItem(209_867L, TitleKind.TV, null, null, null, 0));
  }

  @Test
  @DisplayName(
      "케이스 165 — search/movie(ko-KR·include_adult=false·page 1):"
          + " 영화는 title·original_title·release_date, popularity를 옮긴다")
  void searchesMovies() {
    tmdb.expect(requestTo(containsString("/3/search/movie")))
        .andExpect(queryParam("query", "ponyo"))
        .andExpect(queryParam("language", "ko-KR"))
        .andExpect(queryParam("include_adult", "false"))
        .andExpect(queryParam("page", "1"))
        .andRespond(
            json(
                """
                {"results":[{"id":12429,"title":"벼랑 위의 포뇨","original_title":"崖の上のポニョ",
                             "release_date":"2008-07-19","popularity":9.8},
                            {"id":1,"title":"포뇨 메이킹","original_title":"Ponyo Making","release_date":""}]}
                """));
    tmdb.expect(requestTo(containsString("/3/search/tv")))
        .andRespond(
            json(
                """
                {"results":[{"id":12429,"name":"Téléfrançais!","original_name":"Téléfrançais!",
                             "first_air_date":"1984-01-01","popularity":3.1}]}
                """));

    assertThat(client.searchByName(TitleKind.MOVIE, "ponyo", deadline()))
        .containsExactly(
            new SearchItem(12_429L, TitleKind.MOVIE, "벼랑 위의 포뇨", "崖の上のポニョ", "2008-07-19", 9.8),
            new SearchItem(1L, TitleKind.MOVIE, "포뇨 메이킹", "Ponyo Making", null, 0));
    assertThat(client.searchByName(TitleKind.TV, "ponyo", deadline()))
        .containsExactly(
            new SearchItem(
                12_429L, TitleKind.TV, "Téléfrançais!", "Téléfrançais!", "1984-01-01", 3.1));
    tmdb.verify();
  }

  @Test
  @DisplayName("케이스 167 — 영화 ID 조회는 movie/{id} 한 번(ko-KR), 없는 ID는 비어 있다")
  void findsMovieById() {
    tmdb.expect(requestTo(containsString("/3/movie/12429")))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(
            json(
                """
                {"id":12429,"title":"벼랑 위의 포뇨","original_title":"崖の上のポニョ","release_date":"2008-07-19"}
                """));
    tmdb.expect(requestTo(containsString("/3/movie/99999999")))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertThat(client.findById(TitleKind.MOVIE, 12_429L, deadline()))
        .contains(new SearchItem(12_429L, TitleKind.MOVIE, "벼랑 위의 포뇨", "崖の上のポニョ", "2008-07-19", 0));
    assertThat(client.findById(TitleKind.MOVIE, 99_999_999L, deadline())).isEmpty();
    tmdb.verify();
  }

  @Test
  @DisplayName(
      "케이스 169·174 — 영화 뼈대: movie/{id}를 ko-KR·en-US 각 한 번, 회차 하나(시즌 1·1화) = 영화 제목 한·영·release_date·runtime, 특별편 0"
          + "(번역 있는 한·영 제목은 그대로)")
  void fetchesMovieAsOneEpisode() {
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/movie/12429")))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(
            json(
                """
                {"id":12429,"title":"벼랑 위의 포뇨","original_title":"崖の上のポニョ","original_language":"ja",
                 "release_date":"2008-07-19","runtime":100}
                """));
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/movie/12429")))
        .andExpect(queryParam("language", "en-US"))
        .andRespond(
            json(
                """
                {"id":12429,"title":"Ponyo","original_title":"崖の上のポニョ","original_language":"ja",
                 "release_date":"2008-07-19","runtime":100}
                """));

    Show movie = client.fetchMovie(12_429L, deadline());

    tmdb.verify();
    assertThat(movie.tmdbId()).isEqualTo(12_429L);
    assertThat(movie.nameKo()).isEqualTo("벼랑 위의 포뇨");
    assertThat(movie.nameEn()).isEqualTo("Ponyo");
    assertThat(movie.originalName()).isEqualTo("崖の上のポニョ");
    assertThat(movie.originalLanguage()).isEqualTo("ja");
    assertThat(movie.specialsCount()).isZero();
    assertThat(movie.episodes())
        .containsExactly(
            new ShowEpisode(1, 1, "벼랑 위의 포뇨", "Ponyo", LocalDate.of(2008, 7, 19), 100));
  }

  @Test
  @DisplayName(
      "§5.2 6항 — 번역 없는 영화: en-US title이 original_title과 같고 원어가 영어가 아니면 회차 제목 영어는 null"
          + "(작품명과 같은 규칙, 작품명은 TMDB 값 그대로)")
  void nullsUntranslatedMovieEpisodeTitleEn() {
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/movie/500")))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(
            json(
                """
                {"id":500,"title":"작은 영화","original_title":"小さな映画","original_language":"ja",
                 "release_date":"2020-01-01","runtime":90}
                """));
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/movie/500")))
        .andExpect(queryParam("language", "en-US"))
        .andRespond(
            json(
                """
                {"id":500,"title":"小さな映画","original_title":"小さな映画","original_language":"ja",
                 "release_date":"2020-01-01","runtime":90}
                """));

    Show movie = client.fetchMovie(500L, deadline());

    tmdb.verify();
    assertThat(movie.nameEn()).isEqualTo("小さな映画");
    assertThat(
            TmdbMerge.localizedTitle(
                movie.nameEn(), movie.originalName(), movie.originalLanguage(), "en"))
        .isNull();
    assertThat(movie.episodes())
        .containsExactly(new ShowEpisode(1, 1, "작은 영화", null, LocalDate.of(2020, 1, 1), 90));
  }

  @Test
  @DisplayName(
      "§5.2 6항 — 한국어 번역 없는 영화: ko-KR title이 original_title과 같고 원어가 한국어가 아니면 회차 제목 한국어는 null"
          + "(작품명과 같은 규칙, 작품명은 TMDB 값 그대로)")
  void nullsUntranslatedMovieEpisodeTitleKo() {
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/movie/501")))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(
            json(
                """
                {"id":501,"title":"小さな映画","original_title":"小さな映画","original_language":"ja",
                 "release_date":"2020-01-01","runtime":90}
                """));
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/movie/501")))
        .andExpect(queryParam("language", "en-US"))
        .andRespond(
            json(
                """
                {"id":501,"title":"Little Movie","original_title":"小さな映画","original_language":"ja",
                 "release_date":"2020-01-01","runtime":90}
                """));

    Show movie = client.fetchMovie(501L, deadline());

    tmdb.verify();
    assertThat(movie.nameKo()).isEqualTo("小さな映画");
    assertThat(
            TmdbMerge.localizedTitle(
                movie.nameKo(), movie.originalName(), movie.originalLanguage(), "ko"))
        .isNull();
    assertThat(movie.episodes())
        .containsExactly(new ShowEpisode(1, 1, null, "Little Movie", LocalDate.of(2020, 1, 1), 90));
  }

  @Test
  @DisplayName("§5.2 6항 — 원어가 영어인 영화는 en-US title이 original_title과 같아도 회차 제목 영어를 둔다")
  void keepsEnglishOriginalMovieEpisodeTitleEn() {
    tmdb.expect(requestTo(containsString("/3/movie/14160")))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(
            json(
                """
                {"title":"업","original_title":"Up","original_language":"en","release_date":"2009-05-28"}
                """));
    tmdb.expect(requestTo(containsString("/3/movie/14160")))
        .andExpect(queryParam("language", "en-US"))
        .andRespond(
            json(
                """
                {"title":"Up","original_title":"Up","original_language":"en","release_date":"2009-05-28"}
                """));

    assertThat(client.fetchMovie(14_160L, deadline()).episodes())
        .extracting(ShowEpisode::titleEn)
        .containsExactly("Up");
  }

  @Test
  @DisplayName(
      "케이스 171b — 원어가 ja여도 original_title이 라틴 문자면 en-US title이 원제와 같아도 회차 제목 영어를 둔다(SD-39)")
  void keepsLatinOriginalMovieEpisodeTitleEn() {
    tmdb.expect(requestTo(containsString("/3/movie/1010581")))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(
            json(
                """
                {"title":"더 퍼스트 슬램덩크","original_title":"THE FIRST SLAM DUNK","original_language":"ja",
                 "release_date":"2022-12-03"}
                """));
    tmdb.expect(requestTo(containsString("/3/movie/1010581")))
        .andExpect(queryParam("language", "en-US"))
        .andRespond(
            json(
                """
                {"title":"THE FIRST SLAM DUNK","original_title":"THE FIRST SLAM DUNK","original_language":"ja",
                 "release_date":"2022-12-03"}
                """));

    Show movie = client.fetchMovie(1_010_581L, deadline());

    assertThat(movie.episodes())
        .extracting(ShowEpisode::titleEn)
        .containsExactly("THE FIRST SLAM DUNK");
    assertThat(
            TmdbMerge.localizedTitle(
                movie.nameEn(), movie.originalName(), movie.originalLanguage(), "en"))
        .as("작품명 영어도 같은 결과")
        .isEqualTo("THE FIRST SLAM DUNK");
  }

  @Test
  @DisplayName("§5.2 6항 — 원어가 한국어인 영화는 ko-KR title이 original_title과 같아도 회차 제목 한국어를 둔다")
  void keepsKoreanOriginalMovieEpisodeTitleKo() {
    tmdb.expect(requestTo(containsString("/3/movie/496243")))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(
            json(
                """
                {"title":"기생충","original_title":"기생충","original_language":"ko","release_date":"2019-05-30"}
                """));
    tmdb.expect(requestTo(containsString("/3/movie/496243")))
        .andExpect(queryParam("language", "en-US"))
        .andRespond(
            json(
                """
                {"title":"Parasite","original_title":"기생충","original_language":"ko","release_date":"2019-05-30"}
                """));

    assertThat(client.fetchMovie(496_243L, deadline()).episodes().getFirst())
        .satisfies(
            episode -> {
              assertThat(episode.titleKo()).isEqualTo("기생충");
              assertThat(episode.titleEn()).isEqualTo("Parasite");
            });
  }

  @Test
  @DisplayName("TV 회차 제목 한·영은 원어 이름과 같아도 그대로 옮긴다 — §5.2 6항의 회차 제목 적용은 영화만이다")
  void keepsTvEpisodeTitleEqualToOriginalName() {
    tmdb.expect(requestTo(containsString("/3/tv/209867")))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(
            json(
                """
                {"name":"장송의 프리렌","original_name":"葬送のフリーレン","original_language":"ja",
                 "seasons":[{"season_number":1,"episode_count":1}],
                 "season/1":{"episodes":[{"episode_number":1,"name":"葬送のフリーレン","air_date":"2023-09-29"}]}}
                """));
    tmdb.expect(requestTo(containsString("/3/tv/209867")))
        .andExpect(queryParam("language", "en-US"))
        .andRespond(
            json(
                """
                {"name":"葬送のフリーレン",
                 "season/1":{"episodes":[{"episode_number":1,"name":"葬送のフリーレン"}]}}
                """));

    assertThat(client.fetchShow(209_867L, deadline()).episodes())
        .singleElement()
        .satisfies(
            episode -> {
              assertThat(episode.titleKo()).isEqualTo("葬送のフリーレン");
              assertThat(episode.titleEn()).isEqualTo("葬送のフリーレン");
            });
  }

  @Test
  @DisplayName("케이스 170 — 개봉일 빈 문자열·runtime 0도 회차 하나로 옮긴다(방영 전·러닝타임 null 판정은 병합이 한다)")
  void keepsUnreleasedMovieAsOneEpisode() {
    tmdb.expect(requestTo(containsString("/3/movie/1")))
        .andExpect(queryParam("language", "ko-KR"))
        .andRespond(json("{\"title\":\"미개봉\",\"release_date\":\"\",\"runtime\":0}"));
    tmdb.expect(requestTo(containsString("/3/movie/1")))
        .andExpect(queryParam("language", "en-US"))
        .andRespond(json("{\"title\":\"Unreleased\",\"release_date\":\"\",\"runtime\":0}"));

    assertThat(client.fetchMovie(1L, deadline()).episodes())
        .containsExactly(new ShowEpisode(1, 1, "미개봉", "Unreleased", null, 0));
  }

  @Test
  @DisplayName("영화 TMDB 404는 not-found(미리보기·추가 404, 다시 받기는 흐름이 502로), 5xx는 tmdb-unavailable")
  void reportsMissingMovie() {
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/movie/1")))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/movie/2")))
        .andRespond(withServerError());

    assertCode(() -> client.fetchMovie(1L, deadline()), ErrorCode.NOT_FOUND);
    assertCode(() -> client.fetchMovie(2L, deadline()), ErrorCode.TMDB_UNAVAILABLE);
  }

  @Test
  @DisplayName(
      "케이스 181 — 배경 목록: tv/{id}(영화 movie/{id}) 한 번,"
          + " language=ko-KR·append_to_response=images·include_image_language=null")
  void fetchesBackdropsOnce() {
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/tv/209867")))
        .andExpect(queryParam("language", "ko-KR"))
        .andExpect(queryParam("append_to_response", "images"))
        .andExpect(queryParam("include_image_language", "null"))
        .andRespond(
            json(
                """
                {"id":209867,"backdrop_path":"/c.jpg",
                 "images":{"backdrops":[
                   {"file_path":"/a.jpg","width":3840,"height":2160,"iso_639_1":null},
                   {"file_path":"/j.jpg","width":1920,"height":1080,"iso_639_1":"ja"},
                   {"file_path":"/c.jpg","width":1280,"height":720,"iso_639_1":null},
                   {"width":1,"height":1,"iso_639_1":null}],
                  "posters":[{"file_path":"/p.jpg","width":1000,"height":1500,"iso_639_1":null}]}}
                """));
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/movie/12429")))
        .andExpect(queryParam("language", "ko-KR"))
        .andExpect(queryParam("append_to_response", "images"))
        .andExpect(queryParam("include_image_language", "null"))
        .andRespond(json("{\"id\":12429,\"backdrop_path\":null,\"images\":{\"backdrops\":[]}}"));

    TmdbTvClient.Backdrops tv = client.fetchBackdrops(TmdbTitleKey.tv(209_867L), deadline());
    TmdbTvClient.Backdrops movie = client.fetchBackdrops(TmdbTitleKey.movie(12_429L), deadline());

    tmdb.verify();
    assertThat(tv.backdropPath()).isEqualTo("/c.jpg");
    assertThat(tv.images())
        .as("받은 그대로 — 거르기·순서는 흐름이 한다. file_path 없는 항목만 버린다")
        .containsExactly(
            new TmdbTvClient.BackdropImage("/a.jpg", 3840, 2160, null),
            new TmdbTvClient.BackdropImage("/j.jpg", 1920, 1080, "ja"),
            new TmdbTvClient.BackdropImage("/c.jpg", 1280, 720, null));
    assertThat(movie.backdropPath()).isNull();
    assertThat(movie.images()).isEmpty();
  }

  @Test
  @DisplayName("케이스 182 — 배경 목록의 TMDB 404·5xx는 모두 502 tmdb-unavailable")
  void foldsBackdropFailures() {
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/tv/1")))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/movie/2")))
        .andRespond(withServerError());

    assertCode(
        () -> client.fetchBackdrops(TmdbTitleKey.tv(1L), deadline()), ErrorCode.TMDB_UNAVAILABLE);
    assertCode(
        () -> client.fetchBackdrops(TmdbTitleKey.movie(2L), deadline()),
        ErrorCode.TMDB_UNAVAILABLE);
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  @Test
  @DisplayName(
      "케이스 194 — 그룹 목록은 tv/{id}/episode_groups 한 번(TMDB 순서), 그룹 상세는 tv/episode_group/{id}, 둘 다 언어 칸 없음")
  void fetchesEpisodeGroups() {
    tmdb.expect(ExpectedCount.once(), requestTo(containsString("/3/tv/209867/episode_groups")))
        .andExpect(request -> assertThat(request.getURI().getQuery()).isNull())
        .andRespond(json(TmdbGroupFixtures.read("frieren-209867-episode-groups")));
    tmdb.expect(
            ExpectedCount.once(),
            requestTo(containsString("/3/tv/episode_group/" + TmdbGroupFixtures.SEASONS)))
        .andExpect(request -> assertThat(request.getURI().getQuery()).isNull())
        .andRespond(
            json(
                TmdbGroupFixtures.read(
                    "frieren-209867-episode-group-" + TmdbGroupFixtures.SEASONS)));

    List<TmdbTvClient.EpisodeGroupSummary> groups = client.fetchEpisodeGroups(209_867L, deadline());
    TmdbTvClient.EpisodeGroup seasons =
        client.fetchEpisodeGroup(TmdbGroupFixtures.SEASONS, deadline()).orElseThrow();

    tmdb.verify();
    assertThat(groups)
        .extracting(TmdbTvClient.EpisodeGroupSummary::name)
        .containsExactly("Absolute Order", "Story Arcs", "Seasons", "Cours", "剧集");
    assertThat(groups.get(2))
        .isEqualTo(new TmdbTvClient.EpisodeGroupSummary(TmdbGroupFixtures.SEASONS, "Seasons", 6));
    assertThat(seasons.name()).isEqualTo("Seasons");
    assertThat(seasons.parts())
        .extracting(part -> part.episodes().size())
        .containsExactly(28, 26, 10);
    assertThat(seasons.parts().getFirst().episodes().getFirst())
        .isEqualTo(new TmdbTvClient.GroupEpisode(1, 1, 0, 209_867L));
  }

  @Test
  @DisplayName("케이스 194 — 없는 그룹(404)은 비어 있고, 목록 404·5xx는 502 tmdb-unavailable")
  void foldsEpisodeGroupFailures() {
    tmdb.expect(requestTo(containsString("/3/tv/episode_group/aaaaaaaaaaaaaaaaaaaaaaaa")))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));
    assertThat(client.fetchEpisodeGroup("aaaaaaaaaaaaaaaaaaaaaaaa", deadline())).isEmpty();

    tmdb.reset();
    tmdb.expect(requestTo(containsString("/3/tv/1/episode_groups")))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));
    assertCode(() -> client.fetchEpisodeGroups(1L, deadline()), ErrorCode.TMDB_UNAVAILABLE);

    tmdb.reset();
    tmdb.expect(requestTo(containsString("/3/tv/episode_group/bbbbbbbbbbbbbbbbbbbbbbbb")))
        .andRespond(withServerError());
    assertCode(
        () -> client.fetchEpisodeGroup("bbbbbbbbbbbbbbbbbbbbbbbb", deadline()),
        ErrorCode.TMDB_UNAVAILABLE);
  }

  private static CollectDeadline deadline() {
    return CollectDeadline.startingNow(Clock.systemUTC());
  }

  private static org.springframework.test.web.client.ResponseCreator json(String body) {
    return withSuccess(body, MediaType.APPLICATION_JSON);
  }

  private static String seasons(int from, int to) {
    return IntStream.rangeClosed(from, to)
        .mapToObj(n -> "season/" + n)
        .collect(Collectors.joining(","));
  }

  /** 시즌 {@code total}개(+특별편) 목록과 {@code from..to} 시즌의 회차 둘씩. */
  private static String show(String name, int total, int from, int to) {
    StringBuilder json = new StringBuilder();
    json.append("{\"name\":\"")
        .append(name)
        .append("\",\"original_name\":\"ONE PIECE\",")
        .append(
            "\"original_language\":\"ja\",\"seasons\":[{\"season_number\":0,\"episode_count\":3}");
    for (int n = 1; n <= total; n++) {
      json.append(",{\"season_number\":").append(n).append(",\"episode_count\":2}");
    }
    json.append("]");
    for (int n = from; n <= to; n++) {
      json.append(",\"season/").append(n).append("\":{\"episodes\":[");
      for (int e = 1; e <= 2; e++) {
        if (e > 1) {
          json.append(",");
        }
        json.append("{\"episode_number\":")
            .append(e)
            .append(",\"name\":\"")
            .append(name)
            .append(' ')
            .append(n)
            .append('-')
            .append(e)
            .append("\",\"air_date\":\"2020-01-0")
            .append(e)
            .append("\",\"runtime\":24}");
      }
      json.append("]}");
    }
    return json.append("}").toString();
  }

  private static void assertCode(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, ErrorCode code) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
  }
}
