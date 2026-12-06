package com.yris.cowatch.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository;
import com.yris.cowatch.catalog.service.CatalogStubSeeder;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.stub.FixedCatalogClient;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.StringNode;

/** 작품 상세 — 실제 {@code CatalogClient}와 {@code GET /v1/cowatch/titles/{cowatchTitleId}}. */
class CowatchTitleDetailIntegrationTest extends CatalogIntegrationTestSupport {

  private static final String DETAIL = "/v1/cowatch/titles/{cowatchTitleId}";

  /** 공개 프리렌 — TMDB 시즌 1의 38화, 25화만 빈 링크, 우리 작품 3과 그 회차(4100 + 화)에 이었다. 회차는 섞어 넣는다. */
  private long frieren() {
    long title =
        rows.title("장송의 프리렌", "Frieren: Beyond Journey's End")
            .anime(3)
            .cover("cowatch-cover/1/cover.0011223344556677.img")
            .insert();
    long source = rows.netflixTitle(title, 81_726_714);
    List<Integer> order = new ArrayList<>(IntStream.rangeClosed(1, 38).boxed().toList());
    Collections.shuffle(order, new Random(38));
    for (int n : order) {
      CatalogRows.EpisodeSpec episode =
          rows.episode(title, 1, n).runtime(1_680).ourEpisode(4_100 + n);
      if (n != 25) {
        episode.link(source, 81_700_000 + n);
      }
      episode.insert();
    }
    return title;
  }

  private JsonNode episodeOf(JsonNode body, int number) {
    for (JsonNode season : body.get("seasons")) {
      for (JsonNode episode : season.get("episodes")) {
        if (episode.get("number").asInt() == number) {
          return episode;
        }
      }
    }
    throw new AssertionError("화 " + number + " 없음");
  }

  @Nested
  @DisplayName("회차 모양")
  class EpisodeShape {

    @Test
    @DisplayName("#20 — 공개 작품은 시즌 하나에 38화를 화 순으로, 링크 회차는 OK·문자열 ID·watch 주소·러닝타임으로 준다")
    void publishedTitle() {
      long title = frieren();

      JsonNode body = getOk(DETAIL, title);

      assertThat(body.get("cowatchTitleId").asLong()).isEqualTo(title);
      assertThat(body.get("animeId").asLong()).isEqualTo(3);
      assertThat(body.get("title").get("ko").asString()).isEqualTo("장송의 프리렌");
      assertThat(body.get("seasons")).hasSize(1);
      JsonNode season = body.get("seasons").get(0);
      assertThat(season.get("number").asInt()).isEqualTo(1);
      assertThat(season.get("episodes").valueStream().map(e -> e.get("number").asInt()))
          .containsExactlyElementsOf(IntStream.rangeClosed(1, 38).boxed().toList());
      assertThat(season.get("episodes").valueStream().map(e -> e.get("episodeId").asLong()))
          .containsExactlyElementsOf(
              IntStream.rangeClosed(4_101, 4_138).mapToObj(Long::valueOf).toList());

      JsonNode first = episodeOf(body, 1);
      assertThat(first.get("netflixVideoId")).isEqualTo(StringNode.valueOf("81700001"));
      assertThat(first.get("netflixUrl").asString())
          .isEqualTo("https://www.netflix.com/watch/81700001");
      assertThat(first.get("urlStatus").asString()).isEqualTo("OK");
      assertThat(first.get("runtimeSec").asInt()).isEqualTo(1_680);
      assertThat(first.get("cowatchEpisodeId").asLong())
          .isEqualTo(
              jdbc.sql(
                      "SELECT id FROM cowatch_episode WHERE cowatch_title_id = ? AND episode_number = 1")
                  .param(title)
                  .query(Long.class)
                  .single());
    }

    @Test
    @DisplayName("#21 — 링크가 없는 회차는 ID·주소 null에 MISSING이다")
    void emptyLink() {
      JsonNode episode = episodeOf(getOk(DETAIL, frieren()), 25);

      assertThat(episode.get("netflixVideoId")).isEqualTo(NullNode.getInstance());
      assertThat(episode.get("netflixUrl")).isEqualTo(NullNode.getInstance());
      assertThat(episode.get("urlStatus").asString()).isEqualTo("MISSING");
    }

    @Test
    @DisplayName("#22 — 넷플릭스에서 사라진 회차는 빈 링크와 같은 모양이다")
    void goneLink() {
      long title = frieren();
      jdbc.sql(
              """
              UPDATE cowatch_episode
                 SET gone_video_id = netflix_video_id, netflix_video_id = NULL, link_source = 'MANUAL'
               WHERE cowatch_title_id = ? AND episode_number = 26
              """)
          .param(title)
          .update();
      // 이번 릴리스 어드민은 넷플릭스를 두 곳에 쓴다(LD-2) — 링크 표 행도 사라짐 모양으로
      jdbc.sql(
              """
              UPDATE cowatch_episode_link
                 SET gone_video_id = video_id, video_id = NULL, link_source = 'MANUAL'
               WHERE provider = 'NETFLIX'
                 AND cowatch_episode_id = (SELECT id FROM cowatch_episode
                                            WHERE cowatch_title_id = ? AND episode_number = 26)
              """)
          .param(title)
          .update();

      JsonNode body = getOk(DETAIL, title);
      JsonNode gone = episodeOf(body, 26);
      JsonNode empty = episodeOf(body, 25);

      assertThat(gone.get("urlStatus").asString()).isEqualTo("MISSING");
      assertThat(
              List.of(
                  gone.get("netflixVideoId"),
                  gone.get("netflixUrl"),
                  gone.get("urlStatus"),
                  gone.get("links")))
          .isEqualTo(
              List.of(
                  empty.get("netflixVideoId"),
                  empty.get("netflixUrl"),
                  empty.get("urlStatus"),
                  empty.get("links")));
    }

    @Test
    @DisplayName("#23 — TMDB에서 빠진 회차도 링크가 있으면 OK로 나간다")
    void tmdbMissingStillLinked() {
      long title = rows.title("작품", null).insert();
      long source = rows.netflixTitle(title, 80_000_001);
      rows.episode(title, 1, 1).link(source, 81_000_001).tmdbMissing().insert();

      assertThat(episodeOf(getOk(DETAIL, title), 1).get("urlStatus").asString()).isEqualTo("OK");
    }

    @Test
    @DisplayName("#24 — 방영일이 내일로 밀린 회차와 방영일 없는 회차도 나간다")
    void airDateDoesNotFilter() {
      long title = rows.title("작품", null).insert();
      rows.episode(title, 1, 1).airDate(LocalDate.now().plusDays(1)).insert();
      rows.episode(title, 1, 2).insert();

      assertThat(
              catalogClient.findSupportedTitle(title).orElseThrow().seasons().getFirst().episodes())
          .extracting(Episode::number)
          .containsExactly(1, 2);
    }

    @Test
    @DisplayName("#38 — 이은 우리 회차가 core에서 없어져도 그 ID를 그대로 준다")
    void danglingEpisodeId() {
      long title = rows.title("작품", null).insert();
      rows.episode(title, 1, 1).ourEpisode(99_999).insert();

      assertThat(episodeOf(getOk(DETAIL, title), 1).get("episodeId").asLong()).isEqualTo(99_999);
    }
  }

  @Nested
  @DisplayName("작품 모양")
  class TitleShape {

    @Test
    @DisplayName("#25 — 잇지 않은 작품은 animeId와 모든 episodeId가 null이다")
    void unlinkedTitle() {
      long title = rows.title("귀환자의 마법은 특별해야 합니다", "A Returner's Magic Should Be Special").insert();
      rows.episode(title, 1, 1).insert();
      rows.episode(title, 1, 2).insert();

      JsonNode body = getOk(DETAIL, title);

      assertThat(body.get("animeId")).isEqualTo(NullNode.getInstance());
      assertThat(body.get("seasons").get(0).get("episodes").valueStream())
          .allSatisfy(
              episode -> assertThat(episode.get("episodeId")).isEqualTo(NullNode.getInstance()));
    }

    @Test
    @DisplayName("#26 — 시즌은 번호 순, 시즌 안은 화 순이다")
    void seasonsInOrder() {
      long title = rows.title("작품", null).insert();
      rows.episode(title, 2, 2).insert();
      rows.episode(title, 1, 3).insert();
      rows.episode(title, 3, 1).insert();
      rows.episode(title, 2, 1).insert();
      rows.episode(title, 1, 1).insert();

      SupportedTitle found = catalogClient.findSupportedTitle(title).orElseThrow();

      assertThat(found.seasons())
          .extracting(
              season ->
                  season.number() + ":" + season.episodes().stream().map(Episode::number).toList())
          .containsExactly("1:[1, 3]", "2:[1, 2]", "3:[1]");
    }

    @Test
    @DisplayName("#27 — 한 우리 작품에 이은 두 같이보기 작품은 따로 나가고 둘 다 그 animeId를 싣는다")
    void twoTitlesOnOneAnime() {
      long first = rows.title("A 작품", null).anime(3).insert();
      long second = rows.title("B 작품", null).anime(3).insert();

      assertThat(catalogClient.findSupportedTitle(first).orElseThrow())
          .extracting(SupportedTitle::cowatchTitleId, SupportedTitle::animeId)
          .containsExactly(first, 3L);
      assertThat(catalogClient.findSupportedTitle(second).orElseThrow())
          .extracting(SupportedTitle::cowatchTitleId, SupportedTitle::animeId)
          .containsExactly(second, 3L);
    }

    @Test
    @DisplayName("#28 — 작품명은 없거나 공백뿐인 언어를 null로 낸다")
    void titleNames() {
      long koOnly = rows.title("한국어만", null).insert();
      long none = rows.title(null, null).insert();
      long blankEn = rows.title("영어 공백", "   ").insert();

      assertThat(catalogClient.findSupportedTitle(koOnly).orElseThrow().title())
          .isEqualTo(new AnimeTitle("한국어만", null));
      assertThat(catalogClient.findSupportedTitle(none).orElseThrow().title())
          .isEqualTo(new AnimeTitle(null, null));
      assertThat(catalogClient.findSupportedTitle(blankEn).orElseThrow().title())
          .isEqualTo(new AnimeTitle("영어 공백", null));

      JsonNode title = getOk(DETAIL, none).get("title");
      assertThat(title.propertyNames()).containsExactlyInAnyOrder("ko", "en");
      assertThat(title.get("ko")).isEqualTo(NullNode.getInstance());
    }

    @Test
    @DisplayName("#29 — 포스터 키 둘은 서버 안 조회에만 있는 그대로 싣고(배너를 목록용으로 채우지 않음) REST 상세에는 칸조차 없다")
    void posterAssetKeys() {
      long both =
          rows.title("둘 다", null)
              .cover("cowatch-cover/9/cover.aa.img")
              .banner("cowatch-cover/9/banner.bb.img")
              .insert();
      long coverOnly = rows.title("목록용만", null).cover("cowatch-cover/10/cover.cc.img").insert();
      long none = rows.title("둘 다 지움", null).insert();

      assertThat(catalogClient.findSupportedTitle(both).orElseThrow())
          .extracting(SupportedTitle::coverAssetKey, SupportedTitle::bannerAssetKey)
          .containsExactly("cowatch-cover/9/cover.aa.img", "cowatch-cover/9/banner.bb.img");
      assertThat(catalogClient.findSupportedTitle(coverOnly).orElseThrow())
          .extracting(SupportedTitle::coverAssetKey, SupportedTitle::bannerAssetKey)
          .containsExactly("cowatch-cover/10/cover.cc.img", null);
      assertThat(catalogClient.findSupportedTitle(none).orElseThrow())
          .extracting(SupportedTitle::coverAssetKey, SupportedTitle::bannerAssetKey)
          .containsExactly(null, null);
      for (long id : List.of(both, coverOnly, none)) {
        JsonNode body = getOk(DETAIL, id);
        assertThat(body.get("coverAssetKey")).isNull();
        assertThat(body.get("bannerAssetKey")).isNull();
      }
    }

    @Test
    @DisplayName("#30 — 회차가 없는 공개 작품은 200과 빈 시즌 목록이다")
    void noEpisodes() {
      long title = rows.title("회차 없음", null).insert();

      JsonNode seasons = getOk(DETAIL, title).get("seasons");

      assertThat(seasons).isInstanceOf(ArrayNode.class).isEmpty();
    }

    @Test
    @DisplayName("#35 — 회차 제목·통산 번호·원천 칸 이름이 본문에 없고 객체마다 키가 계약 칸과 같다(null도 키가 있다)")
    void onlyContractFields() {
      long title =
          rows.title("작품", null)
              .cover("cowatch-cover/1/cover.aa.img")
              .banner("cowatch-cover/1/banner.bb.img")
              .insert();
      rows.episode(title, 1, 1).episodeTitle("TMDB회차표식").cumulative(777).insert();

      MvcTestResult result = mvc.get().uri(DETAIL, title).exchange();
      String raw =
          new String(
              result.getResponse().getContentAsByteArray(),
              java.nio.charset.StandardCharsets.UTF_8);
      JsonNode body = body(result);

      assertThat(raw)
          .doesNotContain(
              "TMDB회차표식",
              "777",
              "cumulativeNumber",
              "titleKo",
              "coverAssetKey",
              "bannerAssetKey",
              "cowatch-cover/");
      assertThat(body.propertyNames())
          .containsExactlyInAnyOrder("cowatchTitleId", "animeId", "title", "seasons");
      assertThat(body.get("title").propertyNames()).containsExactlyInAnyOrder("ko", "en");
      JsonNode season = body.get("seasons").get(0);
      assertThat(season.propertyNames()).containsExactlyInAnyOrder("number", "episodes");
      assertThat(season.get("episodes").get(0).propertyNames())
          .containsExactlyInAnyOrder(
              "cowatchEpisodeId",
              "episodeId",
              "number",
              "netflixVideoId",
              "netflixUrl",
              "urlStatus",
              "runtimeSec",
              "links");
    }

    @Test
    @DisplayName("#35b — 영화는 시즌 1·1화인 회차 하나로 TV와 같은 모양으로 나가고, 상세·목록·서버 안 조회 어디에도 종류 칸이 없다")
    void movieHasTvShapeWithoutKind() {
      long movie = rows.title("벼랑 위의 포뇨", "Ponyo").insert();
      jdbc.sql("UPDATE cowatch_title SET kind = 'MOVIE' WHERE id = ?").param(movie).update();
      // 넷플릭스 영화는 시청 링크가 하나라 회차 ID가 작품 ID와 같다(SD-32)
      long source = rows.netflixTitle(movie, 70_106_454);
      long episode = rows.episode(movie, 1, 1).link(source, 70_106_454).runtime(6_120).insert();

      assertThat(catalogClient.findSupportedTitle(movie).orElseThrow())
          .isEqualTo(
              new SupportedTitle(
                  movie,
                  null,
                  new AnimeTitle("벼랑 위의 포뇨", "Ponyo"),
                  null,
                  null,
                  List.of(
                      new Season(
                          1,
                          List.of(
                              new Episode(
                                  episode,
                                  null,
                                  1,
                                  "70106454",
                                  "https://www.netflix.com/watch/70106454",
                                  "OK",
                                  6_120))))));
      assertThat(SupportedTitle.class.getRecordComponents())
          .extracting(RecordComponent::getName)
          .containsExactly(
              "cowatchTitleId", "animeId", "title", "coverAssetKey", "bannerAssetKey", "seasons");

      MvcTestResult result = mvc.get().uri(DETAIL, movie).exchange();
      assertThat(result).hasStatusOk();
      String raw = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
      assertThat(raw).doesNotContain("kind", "MOVIE");
      JsonNode body = body(result);
      assertThat(body.propertyNames())
          .containsExactlyInAnyOrder("cowatchTitleId", "animeId", "title", "seasons");
      assertThat(body.get("seasons")).hasSize(1);
      JsonNode season = body.get("seasons").get(0);
      assertThat(season.propertyNames()).containsExactlyInAnyOrder("number", "episodes");
      assertThat(season.get("number").asInt()).isEqualTo(1);
      assertThat(season.get("episodes")).hasSize(1);
      JsonNode only = season.get("episodes").get(0);
      assertThat(only.propertyNames())
          .containsExactlyInAnyOrder(
              "cowatchEpisodeId",
              "episodeId",
              "number",
              "netflixVideoId",
              "netflixUrl",
              "urlStatus",
              "runtimeSec",
              "links");
      assertThat(only.get("number").asInt()).isEqualTo(1);
      assertThat(only.get("urlStatus").asString()).isEqualTo("OK");

      JsonNode item = getOk("/v1/cowatch/titles").get("items").get(0);
      assertThat(item.propertyNames())
          .containsExactlyInAnyOrder("cowatchTitleId", "animeId", "title", "coverAssetUrl");
      assertThat(item.get("cowatchTitleId").asLong()).isEqualTo(movie);
    }

    @Test
    @DisplayName("#81 — 정기 갱신을 켠 공개 작품과 끈 공개 작품은 상세·목록 모양이 같고 어디에도 정기 갱신 칸이 없으며 목록에 둘 다 나온다")
    void autoRefreshIsNotServed() {
      long on = rows.title("약사의 혼잣말", "The Apothecary Diaries").insert();
      long off = rows.title("장송의 프리렌", "Frieren: Beyond Journey's End").insert();
      jdbc.sql("UPDATE cowatch_title SET auto_refresh = true WHERE id = ?").param(on).update();
      for (long title : List.of(on, off)) {
        long source = rows.netflixTitle(title, 81_000_000 + title);
        rows.episode(title, 1, 1).link(source, 82_000_000 + title).runtime(1_440).insert();
      }

      List<JsonNode> details = new ArrayList<>();
      for (long title : List.of(on, off)) {
        MvcTestResult result = mvc.get().uri(DETAIL, title).exchange();
        assertThat(result).hasStatusOk();
        String raw =
            new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(raw).doesNotContain("autoRefresh", "auto_refresh");
        details.add(body(result));
      }
      assertThat(details.get(0).propertyNames())
          .containsExactlyInAnyOrderElementsOf(details.get(1).propertyNames())
          .containsExactlyInAnyOrder("cowatchTitleId", "animeId", "title", "seasons");
      assertThat(details.get(0).get("seasons").get(0).get("episodes").get(0).propertyNames())
          .containsExactlyInAnyOrderElementsOf(
              details.get(1).get("seasons").get(0).get("episodes").get(0).propertyNames());

      MvcTestResult list = mvc.get().uri("/v1/cowatch/titles").exchange();
      assertThat(list).hasStatusOk();
      assertThat(new String(list.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8))
          .doesNotContain("autoRefresh", "auto_refresh");
      JsonNode items = body(list).get("items");
      assertThat(items.valueStream().map(item -> item.get("cowatchTitleId").asLong()))
          .containsExactlyInAnyOrder(on, off);
      for (JsonNode item : items) {
        assertThat(item.propertyNames())
            .containsExactlyInAnyOrder("cowatchTitleId", "animeId", "title", "coverAssetUrl");
      }
    }
  }

  @Nested
  @DisplayName("같이보기 번호")
  class CowatchNumbering {

    /** 시즌 묶음 요약 — {@code 시즌:[화…]}. */
    private List<String> seasonsOf(long title) {
      return catalogClient.findSupportedTitle(title).orElseThrow().seasons().stream()
          .map(
              season ->
                  season.number() + ":" + season.episodes().stream().map(Episode::number).toList())
          .toList();
    }

    private long episodeRowId(long title, int tmdbSeason, int tmdbEpisode) {
      return jdbc.sql(
              """
              SELECT id FROM cowatch_episode
               WHERE cowatch_title_id = ? AND tmdb_season_number = ? AND tmdb_episode_number = ?
              """)
          .params(title, tmdbSeason, tmdbEpisode)
          .query(Long.class)
          .single();
    }

    @Test
    @DisplayName("#75 — TMDB 1시즌 29~38화를 2시즌 1~10화로 다시 매긴 프리렌은 같이보기 번호로 두 시즌에 묶이고 회차 ID·링크는 그대로다")
    void groupsByCowatchNumbers() {
      long title = rows.title("장송의 프리렌", "Frieren: Beyond Journey's End").insert();
      long source = rows.netflixTitle(title, 81_726_714);
      for (int n = 1; n <= 38; n++) {
        CatalogRows.EpisodeSpec episode =
            n <= 28 ? rows.episode(title, 1, n) : rows.episode(title, 2, n - 28).fromTmdb(1, n);
        episode.link(source, 81_700_000 + n).runtime(1_680).insert();
      }

      assertThat(seasonsOf(title))
          .containsExactly(
              "1:" + IntStream.rangeClosed(1, 28).boxed().toList(),
              "2:" + IntStream.rangeClosed(1, 10).boxed().toList());

      JsonNode body = getOk(DETAIL, title);
      assertThat(body.get("seasons")).hasSize(2);
      JsonNode secondSeason = body.get("seasons").get(1);
      assertThat(secondSeason.get("number").asInt()).isEqualTo(2);
      JsonNode firstOfSecond = secondSeason.get("episodes").get(0);
      assertThat(firstOfSecond.get("number").asInt()).isEqualTo(1);
      assertThat(firstOfSecond.get("cowatchEpisodeId").asLong())
          .as("TMDB 1시즌 29화의 행 그대로")
          .isEqualTo(episodeRowId(title, 1, 29));
      assertThat(firstOfSecond.get("netflixVideoId")).isEqualTo(StringNode.valueOf("81700029"));
      assertThat(firstOfSecond.get("urlStatus").asString()).isEqualTo("OK");
    }

    @Test
    @DisplayName("#76 — 직접 추가한 회차도 지우지 않았으면 시즌·화 순 자리에 TMDB 회차와 같은 모양으로 나간다")
    void manuallyAddedEpisodesAreServed() {
      long title = rows.title("작품", null).insert();
      long source = rows.netflixTitle(title, 80_000_076);
      for (int n = 1; n <= 3; n++) {
        rows.episode(title, 1, n).runtime(1_440).insert();
      }
      long noLink = rows.episode(title, 1, 4).manuallyAdded().runtime(1_500).insert();
      long linked =
          rows.episode(title, 2, 1)
              .manuallyAdded()
              .runtime(1_560)
              .link(source, 81_000_201)
              .insert();

      assertThat(seasonsOf(title)).containsExactly("1:[1, 2, 3, 4]", "2:[1]");

      JsonNode body = getOk(DETAIL, title);
      JsonNode fourth = body.get("seasons").get(0).get("episodes").get(3);
      assertThat(fourth.get("cowatchEpisodeId").asLong()).isEqualTo(noLink);
      assertThat(fourth.get("netflixVideoId")).isEqualTo(NullNode.getInstance());
      assertThat(fourth.get("urlStatus").asString()).isEqualTo("MISSING");
      assertThat(fourth.get("runtimeSec").asInt()).isEqualTo(1_500);
      JsonNode secondSeason = body.get("seasons").get(1).get("episodes").get(0);
      assertThat(secondSeason.get("cowatchEpisodeId").asLong()).isEqualTo(linked);
      assertThat(secondSeason.get("netflixUrl").asString())
          .isEqualTo("https://www.netflix.com/watch/81000201");
      assertThat(secondSeason.get("urlStatus").asString()).isEqualTo("OK");
      assertThat(secondSeason.get("runtimeSec").asInt()).isEqualTo(1_560);
    }

    @Test
    @DisplayName("#77 — 화·통산 번호를 -id로 비켜 지운 직접 추가 회차는 나가지 않고, 같은 번호로 다시 추가한 회차만 나간다")
    void deletedManualEpisodeIsHidden() {
      long title = rows.title("작품", null).insert();
      for (int n = 1; n <= 3; n++) {
        rows.episode(title, 1, n).insert();
      }
      long removed = rows.episode(title, 1, 4).manuallyAdded().runtime(1_500).insert();
      jdbc.sql(
              """
              UPDATE cowatch_episode
                 SET deleted_at = now(), episode_number = -id, cumulative_number = -id
               WHERE id = ?
              """)
          .param(removed)
          .update();

      assertThat(seasonsOf(title)).containsExactly("1:[1, 2, 3]");

      long again = rows.episode(title, 1, 4).manuallyAdded().runtime(1_500).insert();
      JsonNode episodes = getOk(DETAIL, title).get("seasons").get(0).get("episodes");
      assertThat(episodes.valueStream().map(e -> e.get("number").asInt()))
          .containsExactly(1, 2, 3, 4);
      assertThat(episodes.get(3).get("cowatchEpisodeId").asLong()).isEqualTo(again);
      assertThat(episodes.valueStream().map(e -> e.get("cowatchEpisodeId").asLong()))
          .doesNotContain(removed);
    }

    @Test
    @DisplayName("#78 — 그룹·원래 번호·자동 번호·번호 출처는 상세 본문과 서버 안 조회 어디에도 칸도 값도 없다")
    void numberingColumnsAreNotServed() {
      long title = rows.title("장송의 프리렌", null).insert();
      jdbc.sql(
              """
              UPDATE cowatch_title
                 SET tmdb_episode_group_id = '679231eba8ce3489ceb57efc',
                     tmdb_episode_group_name = 'Seasons'
               WHERE id = ?
              """)
          .param(title)
          .update();
      rows.episode(title, 2, 1).fromTmdb(1, 29).insert();
      long fixed = rows.episode(title, 3, 7).fromTmdb(1, 30).insert();
      jdbc.sql(
              """
              UPDATE cowatch_episode
                 SET number_source = 'MANUAL', auto_season_number = 2, auto_episode_number = 2
               WHERE id = ?
              """)
          .param(fixed)
          .update();
      rows.episode(title, 3, 8).manuallyAdded().runtime(1_500).insert();

      MvcTestResult result = mvc.get().uri(DETAIL, title).exchange();
      assertThat(result).hasStatusOk();
      String raw = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
      assertThat(raw)
          .doesNotContain(
              "679231eba8ce3489ceb57efc",
              "Seasons",
              "tmdbEpisodeGroup",
              "tmdbSeasonNumber",
              "tmdbEpisodeNumber",
              "autoSeasonNumber",
              "autoEpisodeNumber",
              "numberSource",
              "manuallyAdded",
              "MANUAL",
              "TMDB");
      JsonNode body = body(result);
      assertThat(body.propertyNames())
          .containsExactlyInAnyOrder("cowatchTitleId", "animeId", "title", "seasons");
      assertThat(body.get("seasons").valueStream().map(season -> season.get("number").asInt()))
          .containsExactly(2, 3);
      for (JsonNode season : body.get("seasons")) {
        assertThat(season.propertyNames()).containsExactlyInAnyOrder("number", "episodes");
        for (JsonNode episode : season.get("episodes")) {
          assertThat(episode.propertyNames())
              .containsExactlyInAnyOrder(
                  "cowatchEpisodeId",
                  "episodeId",
                  "number",
                  "netflixVideoId",
                  "netflixUrl",
                  "urlStatus",
                  "runtimeSec",
                  "links");
        }
      }
      assertThat(Episode.class.getRecordComponents())
          .extracting(RecordComponent::getName)
          .containsExactly(
              "cowatchEpisodeId",
              "episodeId",
              "number",
              "netflixVideoId",
              "netflixUrl",
              "urlStatus",
              "runtimeSec",
              "links");
      assertThat(Season.class.getRecordComponents())
          .extracting(RecordComponent::getName)
          .containsExactly("number", "episodes");
    }
  }

  /**
   * OTT 링크 — 표시 이름의 {@code FDH-409 케이스 n}은 {@code
   * yris-docs/story/fdh-409-같이보기-tving-지원/fdh-410-tving-계약-db/spec.md} §4 케이스 표 번호다. A1·A2는 {@code
   * stub} 기동 시드와 같은 코드로 표에 넣고 실제 구현으로 읽는다.
   */
  @Nested
  @DisplayName("OTT 링크")
  class OttLinks {

    private static final String A1 = "/v1/cowatch/titles/17";

    private void seedStubTitles() {
      new CatalogStubSeeder(new FixedCatalogClient(), new CatalogStubSeedRepository(jdbc)).seed();
    }

    @Test
    @DisplayName(
        "FDH-409 케이스 18·#66 — A1 1화는 옛 네 칸이 넷플릭스 그대로이고 links가 NETFLIX(1560, 구간 없음)·TVING(E003278306,"
            + " 1446, 오프닝 0~11, 요약 없음)·COUPANG_PLAY(1화 UUID, /play/<UUID>/episode, 1440, 구간 없음) 순이다")
    void a1FirstEpisode() {
      seedStubTitles();

      JsonNode first = episodeOf(getOk(A1), 1);

      assertThat(first.get("netflixVideoId").asString()).isEqualTo("81000201");
      assertThat(first.get("netflixUrl").asString())
          .isEqualTo("https://www.netflix.com/watch/81000201");
      assertThat(first.get("urlStatus").asString()).isEqualTo("OK");
      assertThat(first.get("runtimeSec").asInt()).isEqualTo(1_560);
      assertThat(first.get("links"))
          .isEqualTo(
              JSON.readTree(
                  """
                  [{"provider":"NETFLIX","videoId":"81000201",
                    "url":"https://www.netflix.com/watch/81000201",
                    "runtimeSec":1560,"openingSec":null,"recapSec":null},
                   {"provider":"TVING","videoId":"E003278306",
                    "url":"https://www.tving.com/player/E003278306",
                    "runtimeSec":1446,"openingSec":[0,11],"recapSec":null},
                   {"provider":"COUPANG_PLAY","videoId":"21d1ec6a-7c50-402e-acda-8bf722bf65af",
                    "url":"https://www.coupangplay.com/play/21d1ec6a-7c50-402e-acda-8bf722bf65af/episode",
                    "runtimeSec":1440,"openingSec":null,"recapSec":null}]
                  """));
    }

    @Test
    @DisplayName("FDH-409 케이스 19 — A1 2화 TVING 링크는 오프닝·요약 구간이 null이다")
    void a1SecondEpisodeHasNoIntervals() {
      seedStubTitles();

      JsonNode tving = episodeOf(getOk(A1), 2).get("links").get(1);

      assertThat(tving.get("provider").asString()).isEqualTo("TVING");
      assertThat(tving.get("videoId").asString()).isEqualTo("E003278307");
      assertThat(tving.get("openingSec")).isEqualTo(NullNode.getInstance());
      assertThat(tving.get("recapSec")).isEqualTo(NullNode.getInstance());
    }

    @Test
    @DisplayName("FDH-409 케이스 20 — 1화 TVING 링크를 사라짐 모양으로 바꾸면 links에 TVING이 없고 옛 칸은 그대로다")
    void goneTvingLinkIsHidden() {
      seedStubTitles();
      JsonNode before = episodeOf(getOk(A1), 1);
      jdbc.sql(
              """
              UPDATE cowatch_episode_link
                 SET gone_video_id = video_id, video_id = NULL, link_source = 'MANUAL'
               WHERE cowatch_episode_id = 4127 AND provider = 'TVING'
              """)
          .update();

      JsonNode after = episodeOf(getOk(A1), 1);

      assertThat(after.get("links").valueStream().map(link -> link.get("provider").asString()))
          .containsExactly("NETFLIX", "COUPANG_PLAY");
      for (String legacy : List.of("netflixVideoId", "netflixUrl", "urlStatus", "runtimeSec")) {
        assertThat(after.get(legacy)).as(legacy).isEqualTo(before.get(legacy));
      }
    }

    @Test
    @DisplayName(
        "FDH-409 케이스 21 — 넷플릭스 링크 없이 TVING만 있는 회차는 옛 넷플릭스 칸이 null·MISSING이고 links는 TVING 하나다")
    void tvingOnlyEpisode() {
      long title = rows.title("TVING만", null).insert();
      long tving = rows.tvingTitle(title, "P001336142");
      rows.episode(title, 1, 1).runtime(1_560).tving(tving, "E003278306").insert();

      JsonNode episode = episodeOf(getOk(DETAIL, title), 1);

      assertThat(episode.get("netflixVideoId")).isEqualTo(NullNode.getInstance());
      assertThat(episode.get("netflixUrl")).isEqualTo(NullNode.getInstance());
      assertThat(episode.get("urlStatus").asString()).isEqualTo("MISSING");
      assertThat(episode.get("runtimeSec").asInt()).isEqualTo(1_560);
      assertThat(episode.get("links"))
          .isEqualTo(
              JSON.readTree(
                  """
                  [{"provider":"TVING","videoId":"E003278306",
                    "url":"https://www.tving.com/player/E003278306",
                    "runtimeSec":1560,"openingSec":null,"recapSec":null}]
                  """));
    }

    @Test
    @DisplayName(
        "FDH-409 케이스 80 — TVING 영화 링크 M000369589(작품 행 = 그 코드)는 links에 TVING 하나로, 재생 주소"
            + " https://www.tving.com/player/M000369589와 링크 길이 6,840으로 나간다")
    void tvingMovieLink() {
      long movie = rows.title("너의 이름은.", "Your Name.").insert();
      jdbc.sql("UPDATE cowatch_title SET kind = 'MOVIE' WHERE id = ?").param(movie).update();
      long tving = rows.tvingTitle(movie, "M000369589");
      rows.episode(movie, 1, 1)
          .runtime(6_420)
          .tving(tving, "M000369589")
          .tvingRuntime(6_840)
          .insert();

      JsonNode only = episodeOf(getOk(DETAIL, movie), 1);

      assertThat(only.get("netflixVideoId")).isEqualTo(NullNode.getInstance());
      assertThat(only.get("urlStatus").asString()).isEqualTo("MISSING");
      assertThat(only.get("links"))
          .isEqualTo(
              JSON.readTree(
                  """
                  [{"provider":"TVING","videoId":"M000369589",
                    "url":"https://www.tving.com/player/M000369589",
                    "runtimeSec":6840,"openingSec":null,"recapSec":null}]
                  """));
    }

    @Test
    @DisplayName("FDH-409 케이스 23 — A2 2화는 링크가 없어 links가 빈 배열이고 MISSING이다")
    void noLinks() {
      seedStubTitles();

      JsonNode second = episodeOf(getOk("/v1/cowatch/titles/23"), 2);

      assertThat(second.get("links")).isInstanceOf(ArrayNode.class).isEmpty();
      assertThat(second.get("urlStatus").asString()).isEqualTo("MISSING");
    }

    @Test
    @DisplayName("FDH-409 케이스 24 — 지운 회차에 링크 행이 남아 있어도 그 회차는 나가지 않는다")
    void deletedEpisodeWithLinkRow() {
      long title = rows.title("작품", null).insert();
      long tving = rows.tvingTitle(title, "P001336142");
      rows.episode(title, 1, 1).tving(tving, "E003278306").insert();
      long deleted = rows.episode(title, 1, 2).tving(tving, "E003278307").insert();
      jdbc.sql("UPDATE cowatch_episode SET deleted_at = now() WHERE id = ?")
          .param(deleted)
          .update();

      JsonNode body = getOk(DETAIL, title);

      assertThat(body.get("seasons").get(0).get("episodes"))
          .singleElement()
          .satisfies(only -> assertThat(only.get("number").asInt()).isEqualTo(1));
      assertThat(body.toString()).doesNotContain("E003278307");
    }

    @Test
    @DisplayName(
        "FDH-409 케이스 25 — A1 상세의 회차 키는 8개(옛 7 + links), 링크 키는 6개이고 본문에 TVING 작품 코드·묶음·판이 없다")
    void shapeWithoutOttTitleFields() {
      seedStubTitles();

      MvcTestResult result = mvc.get().uri(A1).exchange();
      assertThat(result).hasStatusOk();
      String raw = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
      assertThat(raw)
          .doesNotContain(
              "P001336142",
              "T100003269",
              "84b84af0-277f-4e7f-b936-11c5825c005d",
              "SUB",
              "externalId",
              "bundle",
              "version",
              "ottTitle",
              "goneVideoId");
      for (JsonNode episode : body(result).get("seasons").get(0).get("episodes")) {
        assertThat(episode.propertyNames()).hasSize(8).contains("links");
        assertThat(episode.get("links")).hasSize(3);
        for (JsonNode link : episode.get("links")) {
          assertThat(link.propertyNames())
              .containsExactly(
                  "provider", "videoId", "url", "runtimeSec", "openingSec", "recapSec");
        }
      }
    }
  }

  @Nested
  @DisplayName("없는 작품")
  class NotFound {

    @Test
    @DisplayName("#31 — 비공개 작품은 empty이고 404 cowatch-title-not-found다")
    void unpublished() {
      long title = rows.title("비공개", null).unpublished().insert();

      assertThat(catalogClient.findSupportedTitle(title)).isEmpty();
      assertNotFound(title);
    }

    @Test
    @DisplayName("#32 — 지운 작품은 empty이고 404다")
    void deleted() {
      long title = rows.title("지움", null).unpublished().insert();
      jdbc.sql("UPDATE cowatch_title SET deleted_at = now() WHERE id = ?").param(title).update();

      assertThat(catalogClient.findSupportedTitle(title)).isEmpty();
      assertNotFound(title);
    }

    private void assertNotFound(long title) {
      assertThat(mvc.get().uri(DETAIL, title))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("cowatch-title-not-found");
    }
  }

  @Nested
  @DisplayName("캐시 없음")
  class NoCache {

    @Test
    @DisplayName("#34 — 공개를 끄면 다음 조회가 404이고 러닝타임을 바꾸면 다음 조회가 새 값이다")
    void readsEveryCall() {
      long title = rows.title("작품", null).insert();
      rows.episode(title, 1, 1).runtime(1_500).insert();
      assertThat(episodeOf(getOk(DETAIL, title), 1).get("runtimeSec").asInt()).isEqualTo(1_500);

      jdbc.sql("UPDATE cowatch_episode SET runtime_sec = 1620 WHERE cowatch_title_id = ?")
          .param(title)
          .update();
      assertThat(episodeOf(getOk(DETAIL, title), 1).get("runtimeSec").asInt()).isEqualTo(1_620);

      jdbc.sql("UPDATE cowatch_title SET published = false WHERE id = ?").param(title).update();
      assertThat(mvc.get().uri(DETAIL, title)).hasStatus(HttpStatus.NOT_FOUND);
    }
  }
}
