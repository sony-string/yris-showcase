package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;

import com.yris.admin.common.config.NetflixProviderProperties;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.dto.interdomain.query.TmdbCandidateQuery;
import com.yris.admin.cowatch.dto.interdomain.query.TmdbPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbBackdropsResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbCandidatesResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbPreviewResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.TmdbTvClient.SearchItem;
import com.yris.admin.cowatch.service.WikidataClient.NetflixPairs;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import com.yris.admin.testsupport.MutableClock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 후보 검색의 조립 — TMDB 이름·주소·숫자 검색, TV·영화 섞기, Wikidata 짝, 저장 여부, 빈 이름 채우기, 배경 목록의 거르기·순서(SPEC §4 케이스
 * 11~13·15·16, 163, 165~169·173·175·179·180·182).
 *
 * <p>TMDB·Wikidata 응답 해석은 각 클라이언트 테스트가 본다. 여기서는 무엇을 어떤 순서로 묻고 실패가 어떻게 번지는가다.
 */
class CowatchCollectServiceTest {

  private static final SearchItem FRIEREN =
      new SearchItem(209_867L, TitleKind.TV, "장송의 프리렌", "葬送のフリーレン", "2023-09-29", 50.0);

  private final TmdbTvClient tmdb = mock(TmdbTvClient.class);
  private final WikidataClient wikidata = mock(WikidataClient.class);
  private final CowatchTitleReader reader = mock(CowatchTitleReader.class);

  private final MutableClock clock = new MutableClock(Instant.parse("2026-09-29T03:00:00Z"));

  private final CowatchCollectService service =
      new CowatchCollectService(
          tmdb,
          wikidata,
          reader,
          mock(CowatchTitleWriter.class),
          mock(CowatchAnimeReader.class),
          mock(CowatchAuditTrail.class),
          new NetflixProviderProperties("11111111-2222-3333-4444-555555555555", 103),
          clock);

  @Test
  @DisplayName("케이스 11 — 이름 검색: 209867 항목에 Wikidata 짝 [81726714]·저장 안 됨·wikidataStatus OK")
  void searchesByName() {
    given(tmdb.searchByName(eq(TitleKind.TV), eq("장송의 프리렌"), any())).willReturn(List.of(FRIEREN));
    given(tmdb.searchByName(eq(TitleKind.MOVIE), eq("장송의 프리렌"), any())).willReturn(List.of());
    given(wikidata.netflixIdsByTmdb(any(), any()))
        .willReturn(
            new NetflixPairs(
                Map.of(TmdbTitleKey.tv(209_867L), List.of(81_726_714L)), NetflixPairs.OK));
    given(reader.liveIdsByTmdbIds(any())).willReturn(Map.of());

    TmdbCandidatesResult result = service.tmdbCandidates(new TmdbCandidateQuery(" 장송의 프리렌 "));

    assertThat(result.wikidataStatus()).isEqualTo("OK");
    assertThat(result.items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.tmdbId()).isEqualTo(209_867L);
              assertThat(item.kind()).isEqualTo("TV");
              assertThat(item.netflixTitleIds()).containsExactly(81_726_714L);
              assertThat(item.savedCowatchTitleId()).isNull();
              assertThat(item.originalTitle()).isEqualTo("葬送のフリーレン");
            });
    then(tmdb).should(never()).findById(any(), anyLong(), any());
  }

  @Test
  @DisplayName("케이스 12 — TMDB TV 주소면 ID 조회만, 숫자만이면 ID 결과를 앞에 두고 이름 결과를 중복 없이 잇는다")
  void searchesByUrlAndNumber() {
    given(tmdb.findById(eq(TitleKind.TV), eq(209_867L), any())).willReturn(Optional.of(FRIEREN));
    given(wikidata.netflixIdsByTmdb(any(), any()))
        .willReturn(new NetflixPairs(Map.of(), NetflixPairs.OK));
    given(reader.liveIdsByTmdbIds(any())).willReturn(Map.of());

    assertThat(
            service
                .tmdbCandidates(
                    new TmdbCandidateQuery(
                        "https://www.themoviedb.org/tv/209867-sousou-no-frieren"))
                .items())
        .extracting(TmdbCandidatesResult.Item::tmdbId)
        .containsExactly(209_867L);
    then(tmdb).should(never()).searchByName(any(), anyString(), any());
    then(tmdb).should(never()).findById(eq(TitleKind.MOVIE), anyLong(), any());

    SearchItem eightySix = new SearchItem(86L, TitleKind.TV, "86", "86", null, 1.0);
    SearchItem named = new SearchItem(100_088L, TitleKind.TV, "86―에이티식스―", "86", "2021-04-11", 2.0);
    given(tmdb.findById(eq(TitleKind.TV), eq(86L), any())).willReturn(Optional.of(eightySix));
    given(tmdb.findById(eq(TitleKind.MOVIE), eq(86L), any())).willReturn(Optional.empty());
    given(tmdb.searchByName(eq(TitleKind.TV), eq("86"), any()))
        .willReturn(List.of(named, eightySix));
    given(tmdb.searchByName(eq(TitleKind.MOVIE), eq("86"), any())).willReturn(List.of());

    assertThat(service.tmdbCandidates(new TmdbCandidateQuery("86")).items())
        .extracting(TmdbCandidatesResult.Item::tmdbId)
        .containsExactly(86L, 100_088L);
  }

  @Test
  @DisplayName("케이스 13 — 없는 이름·없는 ID 숫자는 200 빈 items(Wikidata는 부르지 않아도 빈 짝)")
  void emptyResults() {
    given(tmdb.searchByName(any(), anyString(), any())).willReturn(List.of());
    given(tmdb.findById(any(), anyLong(), any())).willReturn(Optional.empty());
    given(wikidata.netflixIdsByTmdb(any(), any()))
        .willReturn(new NetflixPairs(Map.of(), NetflixPairs.OK));
    given(reader.liveIdsByTmdbIds(any())).willReturn(Map.of());

    assertThat(service.tmdbCandidates(new TmdbCandidateQuery("없는작품")).items()).isEmpty();
    assertThat(service.tmdbCandidates(new TmdbCandidateQuery("99999999")).items()).isEmpty();
  }

  @Test
  @DisplayName("케이스 14 — 빈 값·공백만·101자는 400 invalid-query, 외부 호출 없음")
  void rejectsBadQueries() {
    for (String query : new String[] {null, "", "   ", "가".repeat(101)}) {
      assertThatThrownBy(() -> service.tmdbCandidates(new TmdbCandidateQuery(query)))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_QUERY));
    }
    then(tmdb).shouldHaveNoInteractions();
  }

  @Test
  @DisplayName("케이스 15 — Wikidata가 실패하면 TMDB 결과는 그대로, 짝 []·FAILED")
  void keepsTmdbResultsWhenWikidataFails() {
    given(tmdb.searchByName(eq(TitleKind.TV), anyString(), any())).willReturn(List.of(FRIEREN));
    given(tmdb.searchByName(eq(TitleKind.MOVIE), anyString(), any())).willReturn(List.of());
    given(wikidata.netflixIdsByTmdb(any(), any()))
        .willReturn(new NetflixPairs(Map.of(), NetflixPairs.FAILED));
    given(reader.liveIdsByTmdbIds(any())).willReturn(Map.of(TmdbTitleKey.tv(209_867L), 12L));

    TmdbCandidatesResult result = service.tmdbCandidates(new TmdbCandidateQuery("프리렌"));

    assertThat(result.wikidataStatus()).isEqualTo("FAILED");
    assertThat(result.items().getFirst().netflixTitleIds()).isEmpty();
    assertThat(result.items().getFirst().savedCowatchTitleId()).isEqualTo(12L);
  }

  @Test
  @DisplayName("케이스 16 — TMDB 실패는 502 tmdb-unavailable로 그대로 나간다")
  void propagatesTmdbFailure() {
    given(tmdb.searchByName(any(), anyString(), any()))
        .willThrow(CowatchException.tmdbUnavailable("TMDB search/tv returned 503"));

    assertThatThrownBy(() -> service.tmdbCandidates(new TmdbCandidateQuery("프리렌")))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TMDB_UNAVAILABLE));
  }

  @Test
  @DisplayName(
      "케이스 163 — 후보 이름이 비면 다른 쪽으로 채운다: 이름 빔→원제, 원제 빔→이름, 둘 다 빔→「TMDB 209867」, null 없음(이름 검색·ID 조회 둘 다)")
  void fillsBlankCandidateNames() {
    given(wikidata.netflixIdsByTmdb(any(), any()))
        .willReturn(new NetflixPairs(Map.of(), NetflixPairs.OK));
    given(reader.liveIdsByTmdbIds(any())).willReturn(Map.of());

    // 클라이언트가 공백뿐인 name·빈 original_name을 null로 옮긴 모양(TmdbTvClientTest 케이스 163)
    given(tmdb.searchByName(eq(TitleKind.TV), eq("이름빔"), any()))
        .willReturn(
            List.of(new SearchItem(209_867L, TitleKind.TV, null, "葬送のフリーレン", "2023-09-29", 0)));
    assertThat(service.tmdbCandidates(new TmdbCandidateQuery("이름빔")).items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.title()).isEqualTo("葬送のフリーレン");
              assertThat(item.originalTitle()).isEqualTo("葬送のフリーレン");
            });

    given(tmdb.findById(eq(TitleKind.TV), eq(209_867L), any()))
        .willReturn(
            Optional.of(new SearchItem(209_867L, TitleKind.TV, "장송의 프리렌", null, "2023-09-29", 0)));
    given(tmdb.findById(eq(TitleKind.MOVIE), eq(209_867L), any())).willReturn(Optional.empty());
    given(tmdb.searchByName(any(), eq("209867"), any())).willReturn(List.of());
    assertThat(service.tmdbCandidates(new TmdbCandidateQuery("209867")).items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.title()).isEqualTo("장송의 프리렌");
              assertThat(item.originalTitle()).isEqualTo("장송의 프리렌");
            });

    given(tmdb.searchByName(eq(TitleKind.TV), eq("둘다빔"), any()))
        .willReturn(List.of(new SearchItem(209_867L, TitleKind.TV, null, null, null, 0)));
    assertThat(service.tmdbCandidates(new TmdbCandidateQuery("둘다빔")).items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.title()).isEqualTo("TMDB 209867");
              assertThat(item.originalTitle()).isEqualTo("TMDB 209867");
              assertThat(item.firstAirDate()).as("이름만 채운다").isNull();
            });
  }

  @Test
  @DisplayName(
      "케이스 165 — 「포뇨」: TV(3.1)·영화(9.8·1.2) → 영화 9.8 → TV 3.1 → 영화 1.2, 행마다 kind, 영화 firstAirDate = release_date")
  void mixesTvAndMoviesByPopularity() {
    SearchItem tv =
        new SearchItem(12_429L, TitleKind.TV, "Téléfrançais!", "Téléfrançais!", "1984-01-01", 3.1);
    SearchItem ponyo =
        new SearchItem(12_429L, TitleKind.MOVIE, "벼랑 위의 포뇨", "崖の上のポニョ", "2008-07-19", 9.8);
    SearchItem making = new SearchItem(500L, TitleKind.MOVIE, "포뇨 메이킹", "Ponyo Making", null, 1.2);
    given(tmdb.searchByName(eq(TitleKind.TV), eq("포뇨"), any())).willReturn(List.of(tv));
    given(tmdb.searchByName(eq(TitleKind.MOVIE), eq("포뇨"), any()))
        .willReturn(List.of(ponyo, making));
    given(wikidata.netflixIdsByTmdb(any(), any()))
        .willReturn(new NetflixPairs(Map.of(), NetflixPairs.OK));
    given(reader.liveIdsByTmdbIds(any())).willReturn(Map.of());

    List<TmdbCandidatesResult.Item> items =
        service.tmdbCandidates(new TmdbCandidateQuery("포뇨")).items();

    assertThat(items)
        .extracting(TmdbCandidatesResult.Item::kind, TmdbCandidatesResult.Item::tmdbId)
        .containsExactly(tuple("MOVIE", 12_429L), tuple("TV", 12_429L), tuple("MOVIE", 500L));
    assertThat(items.getFirst().firstAirDate()).isEqualTo("2008-07-19");
    assertThat(items.getFirst().title()).isEqualTo("벼랑 위의 포뇨");
  }

  @Test
  @DisplayName("케이스 166 — 같은 popularity: TV·영화면 TV 먼저, 같은 종류 둘이면 TMDB 순서 그대로")
  void breaksPopularityTies() {
    SearchItem tvA = new SearchItem(1L, TitleKind.TV, "A", "A", null, 5.0);
    SearchItem tvB = new SearchItem(2L, TitleKind.TV, "B", "B", null, 5.0);
    SearchItem movieC = new SearchItem(3L, TitleKind.MOVIE, "C", "C", null, 5.0);
    SearchItem movieD = new SearchItem(4L, TitleKind.MOVIE, "D", "D", null, 7.0);

    assertThat(CowatchCollectService.mixByPopularity(List.of(tvA, tvB), List.of(movieC, movieD)))
        .containsExactly(movieD, tvA, tvB, movieC);
    assertThat(CowatchCollectService.mixByPopularity(List.of(tvB, tvA), List.of()))
        .containsExactly(tvB, tvA);
  }

  @Test
  @DisplayName(
      "케이스 167 — 영화 주소(꼬리·언어 경로)는 movie/12429만, 「12429」는 TV·영화 ID 결과가 이 순서로 앞, 이름 결과는 (종류, ID) 중복 없이")
  void searchesMovieUrlAndNumber() {
    SearchItem ponyo =
        new SearchItem(12_429L, TitleKind.MOVIE, "벼랑 위의 포뇨", "崖の上のポニョ", "2008-07-19", 9.8);
    SearchItem tv =
        new SearchItem(12_429L, TitleKind.TV, "Téléfrançais!", "Téléfrançais!", null, 3.1);
    SearchItem other = new SearchItem(777L, TitleKind.TV, "12429 다른 작품", "12429", null, 99.0);
    given(tmdb.findById(eq(TitleKind.MOVIE), eq(12_429L), any())).willReturn(Optional.of(ponyo));
    given(tmdb.findById(eq(TitleKind.TV), eq(12_429L), any())).willReturn(Optional.of(tv));
    given(wikidata.netflixIdsByTmdb(any(), any()))
        .willReturn(new NetflixPairs(Map.of(), NetflixPairs.OK));
    given(reader.liveIdsByTmdbIds(any())).willReturn(Map.of());

    for (String url :
        List.of(
            "https://www.themoviedb.org/movie/12429-ponyo",
            "https://www.themoviedb.org/ko/movie/12429",
            "themoviedb.org/ko-KR/movie/12429")) {
      assertThat(service.tmdbCandidates(new TmdbCandidateQuery(url)).items())
          .extracting(TmdbCandidatesResult.Item::kind, TmdbCandidatesResult.Item::tmdbId)
          .containsExactly(tuple("MOVIE", 12_429L));
    }
    then(tmdb).should(never()).findById(eq(TitleKind.TV), anyLong(), any());
    then(tmdb).should(never()).searchByName(any(), anyString(), any());

    given(tmdb.searchByName(eq(TitleKind.TV), eq("12429"), any())).willReturn(List.of(other, tv));
    given(tmdb.searchByName(eq(TitleKind.MOVIE), eq("12429"), any())).willReturn(List.of(ponyo));

    assertThat(service.tmdbCandidates(new TmdbCandidateQuery("12429")).items())
        .extracting(TmdbCandidatesResult.Item::kind, TmdbCandidatesResult.Item::tmdbId)
        .containsExactly(tuple("TV", 12_429L), tuple("MOVIE", 12_429L), tuple("TV", 777L));
  }

  @Test
  @DisplayName("케이스 168·175 — 저장 여부·Wikidata 짝은 (종류, 번호)로 붙는다: TV 12429만 저장, 짝은 영화에만")
  void attachesByKindAndNumber() {
    SearchItem ponyo =
        new SearchItem(12_429L, TitleKind.MOVIE, "벼랑 위의 포뇨", "崖の上のポニョ", "2008-07-19", 9.8);
    SearchItem tv =
        new SearchItem(12_429L, TitleKind.TV, "Téléfrançais!", "Téléfrançais!", null, 3.1);
    given(tmdb.searchByName(eq(TitleKind.TV), eq("포뇨"), any())).willReturn(List.of(tv));
    given(tmdb.searchByName(eq(TitleKind.MOVIE), eq("포뇨"), any())).willReturn(List.of(ponyo));
    given(
            wikidata.netflixIdsByTmdb(
                eq(Set.of(TmdbTitleKey.movie(12_429L), TmdbTitleKey.tv(12_429L))), any()))
        .willReturn(
            new NetflixPairs(
                Map.of(TmdbTitleKey.movie(12_429L), List.of(70_106_454L)), NetflixPairs.OK));
    given(reader.liveIdsByTmdbIds(any())).willReturn(Map.of(TmdbTitleKey.tv(12_429L), 7L));

    List<TmdbCandidatesResult.Item> items =
        service.tmdbCandidates(new TmdbCandidateQuery("포뇨")).items();

    assertThat(items.get(0).kind()).isEqualTo("MOVIE");
    assertThat(items.get(0).savedCowatchTitleId()).isNull();
    assertThat(items.get(0).netflixTitleIds()).containsExactly(70_106_454L);
    assertThat(items.get(1).kind()).isEqualTo("TV");
    assertThat(items.get(1).savedCowatchTitleId()).isEqualTo(7L);
    assertThat(items.get(1).netflixTitleIds()).isEmpty();
  }

  @Test
  @DisplayName(
      "케이스 179 — 배경 4장(null 3·ja 1), 대표 배경이 null 그림 중 셋째: 3장, 셋째가 첫 자리, 나머지는 TMDB 순서, original·w300 주소")
  void ordersBackdrops() {
    given(reader.tmdbKey(12L)).willReturn(TmdbTitleKey.tv(209_867L));
    given(tmdb.fetchBackdrops(eq(TmdbTitleKey.tv(209_867L)), any()))
        .willReturn(
            new TmdbTvClient.Backdrops(
                "/c.jpg",
                List.of(
                    new TmdbTvClient.BackdropImage("/a.jpg", 3840, 2160, null),
                    new TmdbTvClient.BackdropImage("/j.jpg", 1920, 1080, "ja"),
                    new TmdbTvClient.BackdropImage("/b.jpg", 1920, 1080, null),
                    new TmdbTvClient.BackdropImage("/c.jpg", 1280, 720, null))));

    List<TmdbBackdropsResult.Backdrop> backdrops = service.tmdbBackdrops(12L).backdrops();

    assertThat(backdrops)
        .extracting(TmdbBackdropsResult.Backdrop::filePath)
        .containsExactly("/c.jpg", "/a.jpg", "/b.jpg");
    assertThat(backdrops.getFirst())
        .isEqualTo(
            new TmdbBackdropsResult.Backdrop(
                "/c.jpg",
                1280,
                720,
                "https://image.tmdb.org/t/p/original/c.jpg",
                "https://image.tmdb.org/t/p/w300/c.jpg"));
  }

  @Test
  @DisplayName("케이스 180 — 대표 배경이 ja 그림이면 순서 그대로 / null 그림 0장이면 [] / 영화 작품은 movie 키로 부른다")
  void backdropEdges() {
    TmdbTvClient.BackdropImage a = new TmdbTvClient.BackdropImage("/a.jpg", 3840, 2160, null);
    TmdbTvClient.BackdropImage j = new TmdbTvClient.BackdropImage("/j.jpg", 1920, 1080, "ja");
    TmdbTvClient.BackdropImage b = new TmdbTvClient.BackdropImage("/b.jpg", 1920, 1080, null);

    assertThat(
            CowatchCollectService.orderBackdrops(
                new TmdbTvClient.Backdrops("/j.jpg", List.of(a, j, b))))
        .containsExactly(a, b);
    assertThat(
            CowatchCollectService.orderBackdrops(new TmdbTvClient.Backdrops("/j.jpg", List.of(j))))
        .isEmpty();
    assertThat(
            CowatchCollectService.orderBackdrops(new TmdbTvClient.Backdrops(null, List.of(a, b))))
        .containsExactly(a, b);

    given(reader.tmdbKey(40L)).willReturn(TmdbTitleKey.movie(12_429L));
    given(tmdb.fetchBackdrops(any(), any()))
        .willReturn(new TmdbTvClient.Backdrops(null, List.of()));

    assertThat(service.tmdbBackdrops(40L).backdrops()).isEmpty();
    then(tmdb).should().fetchBackdrops(eq(TmdbTitleKey.movie(12_429L)), any());
  }

  @Test
  @DisplayName("케이스 182 — 배경 목록 실패: TMDB 502는 그대로, 마감 45초를 넘기면 504 collect-timeout")
  void backdropFailures() {
    given(reader.tmdbKey(12L)).willReturn(TmdbTitleKey.tv(209_867L));
    given(tmdb.fetchBackdrops(any(), any()))
        .willThrow(CowatchException.tmdbUnavailable("TMDB tv/209867 returned 503"));

    assertThatThrownBy(() -> service.tmdbBackdrops(12L))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TMDB_UNAVAILABLE));

    reset(tmdb);
    given(tmdb.fetchBackdrops(any(), any()))
        .willAnswer(
            invocation -> {
              clock.setInstant(clock.instant().plusSeconds(46));
              return new TmdbTvClient.Backdrops(null, List.of());
            });

    assertThatThrownBy(() -> service.tmdbBackdrops(12L))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COLLECT_TIMEOUT));
  }

  @Test
  @DisplayName("케이스 169·173 — 미리보기 kind=MOVIE는 movie 뼈대로, kind 없음은 TV 뼈대로 부른다")
  void previewsByKind() {
    given(tmdb.fetchMovie(eq(12_429L), any()))
        .willReturn(
            new TmdbTvClient.Show(
                12_429L,
                "벼랑 위의 포뇨",
                "Ponyo",
                "崖の上のポニョ",
                "ja",
                List.of(
                    new TmdbTvClient.ShowEpisode(
                        1, 1, "벼랑 위의 포뇨", "Ponyo", LocalDate.of(2008, 7, 19), 100)),
                0));
    given(tmdb.fetchShow(eq(12_429L), any()))
        .willReturn(new TmdbTvClient.Show(12_429L, null, null, null, null, List.of(), 0));

    TmdbPreviewResult movie = service.tmdbPreview(new TmdbPreviewQuery("12429", "MOVIE"));
    TmdbPreviewResult tv = service.tmdbPreview(new TmdbPreviewQuery("12429", null));

    assertThat(movie.episodes())
        .singleElement()
        .satisfies(
            episode -> {
              assertThat(episode.cumulativeNumber()).isEqualTo(1);
              assertThat(episode.seasonNumber()).isEqualTo(1);
              assertThat(episode.episodeNumber()).isEqualTo(1);
              assertThat(episode.titleKo()).isEqualTo("벼랑 위의 포뇨");
              assertThat(episode.titleEn()).isEqualTo("Ponyo");
              assertThat(episode.runtimeSec()).isEqualTo(6_120);
            });
    assertThat(movie.specialsSkipped()).isZero();
    assertThat(tv.episodes()).isEmpty();
    then(tmdb).should().fetchMovie(eq(12_429L), any());
    then(tmdb).should().fetchShow(eq(12_429L), any());
  }
}
