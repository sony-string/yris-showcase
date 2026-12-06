package com.yris.admin.cowatch;

import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_NETFLIX;
import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_TMDB;
import static com.yris.admin.cowatch.CowatchFixtures.frierenShow;
import static com.yris.admin.cowatch.CowatchFixtures.netflix;
import static com.yris.admin.cowatch.CowatchFixtures.show;
import static com.yris.admin.cowatch.CowatchFixtures.videos;
import static com.yris.admin.cowatch.CowatchTmdbCollectIT.assertFails;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.willThrow;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.CowatchFixtures.OurAnime;
import com.yris.admin.cowatch.dto.interdomain.command.ChangePublicationCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachNetflixTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand.Link;
import com.yris.admin.cowatch.dto.interdomain.query.CowatchTitlePageQuery;
import com.yris.admin.cowatch.dto.interdomain.query.EpisodeLinkSuggestionQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitlePageResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.EpisodeLinkSuggestionsResult;
import com.yris.admin.cowatch.dto.interdomain.result.PublicationResult;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import com.yris.admin.job.GuideGenJobFixtures;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.node.BooleanNode;

/** 관리 흐름 — 우리 회차 연결, 목록·상태, 공개·삭제(SPEC §4 케이스 96~131 중 통합 층). */
class CowatchTitleManageIT extends CowatchIntegrationTest {

  @Nested
  @DisplayName("연결안")
  class Suggestions {

    @Test
    @DisplayName("케이스 96 — 같이보기 38·우리 38(28+10): 줄 38개, 같은 통산 번호끼리 제안")
    void pairsByCumulativeNumber() {
      long titleId = fixtures.createTitle(frierenShow(38));
      OurAnime anime = fixtures.insertAnime(28, 10);

      EpisodeLinkSuggestionsResult result = suggestions(titleId, anime.animeId());

      assertThat(result.rows()).hasSize(38);
      assertThat(result.rows().get(28).seasonNumber()).isEqualTo(2);
      assertThat(result.rows().get(28).suggestedCowatchEpisodeId())
          .isEqualTo(fixtures.episodeId(titleId, 29));
      assertThat(result.rows())
          .allSatisfy(row -> assertThat(row.suggestedCowatchEpisodeId()).isNotNull());
    }

    @Test
    @DisplayName("케이스 97 — 우리 40이면 39·40줄 제안 null, 같이보기 25·우리 24면 25화는 어느 줄에도 없다")
    void leavesUnmatchedRows() {
      long titleId = fixtures.createTitle(frierenShow(38));
      EpisodeLinkSuggestionsResult longer =
          suggestions(titleId, fixtures.insertAnime(40).animeId());
      assertThat(longer.rows()).hasSize(40);
      assertThat(longer.rows().get(38).suggestedCowatchEpisodeId()).isNull();
      assertThat(longer.rows().get(39).suggestedCowatchEpisodeId()).isNull();

      long shortTitle = fixtures.createTitle(show(2L, "25화 작품", episodes(25)));
      EpisodeLinkSuggestionsResult shorter =
          suggestions(shortTitle, fixtures.insertAnime(24).animeId());
      long episode25 = fixtures.episodeId(shortTitle, 25);
      assertThat(shorter.rows()).hasSize(24);
      assertThat(shorter.rows())
          .noneMatch(row -> Long.valueOf(episode25).equals(row.suggestedCowatchEpisodeId()));
    }

    @Test
    @DisplayName("케이스 98 — A가 우리 1~28화를 쓰면 B 1화 ↔ 우리 29화, 1~28줄은 usedBy A")
    void skipsEpisodesUsedByOtherTitle() {
      OurAnime anime = fixtures.insertAnime(28, 10);
      long titleA = fixtures.createTitle(show(1L, "1기", episodes(28)));
      linkRange(titleA, anime, 1, 28, 0);
      long titleB = fixtures.createTitle(show(2L, "2기", episodes(10)));

      EpisodeLinkSuggestionsResult result = suggestions(titleB, anime.animeId());

      assertThat(result.rows().get(28).suggestedCowatchEpisodeId())
          .isEqualTo(fixtures.episodeId(titleB, 1));
      assertThat(result.rows().subList(0, 28))
          .allSatisfy(
              row -> {
                assertThat(row.usedByCowatchTitleId()).isEqualTo(titleA);
                assertThat(row.suggestedCowatchEpisodeId()).isNull();
              });
    }

    @Test
    @DisplayName("케이스 99 — B가 우리 29~38화를 먼저 쓰면 A 제안이 없다(M = 38)")
    void acceptsCostWhenSecondSeasonFirst() {
      OurAnime anime = fixtures.insertAnime(28, 10);
      long titleB = fixtures.createTitle(show(2L, "2기", episodes(10)));
      linkRange(titleB, anime, 1, 10, 28);
      long titleA = fixtures.createTitle(show(1L, "1기", episodes(28)));

      EpisodeLinkSuggestionsResult result = suggestions(titleA, anime.animeId());

      assertThat(result.rows())
          .allSatisfy(row -> assertThat(row.suggestedCowatchEpisodeId()).isNull());
    }

    @Test
    @DisplayName("케이스 100 — 이미 이은 작품의 연결안은 건너뛰지 않고 currentCowatchEpisodeId를 채운다")
    void keepsOwnPairs() {
      OurAnime anime = fixtures.insertAnime(5);
      long titleId = fixtures.createTitle(show(1L, "작품", episodes(5)));
      linkRange(titleId, anime, 1, 5, 0);

      EpisodeLinkSuggestionsResult result = suggestions(titleId, anime.animeId());

      assertThat(result.rows().getFirst().suggestedCowatchEpisodeId())
          .isEqualTo(fixtures.episodeId(titleId, 1));
      assertThat(result.rows().getFirst().currentCowatchEpisodeId())
          .isEqualTo(fixtures.episodeId(titleId, 1));
      assertThat(result.rows().getFirst().usedByCowatchTitleId()).isNull();
    }

    @Test
    @DisplayName("케이스 101 — 우리 회차가 없으면 rows []이고 {animeId, links: []} 저장은 200")
    void handlesAnimeWithoutEpisodes() {
      long titleId = fixtures.createTitle(frierenShow(3));
      OurAnime anime = fixtures.insertAnime();

      assertThat(suggestions(titleId, anime.animeId()).rows()).isEmpty();
      CowatchTitleResult saved = save(titleId, anime.animeId(), List.of());
      assertThat(saved.anime().animeId()).isEqualTo(anime.animeId());
    }

    @Test
    @DisplayName(
        "케이스 102 — 등록 TMDB 209867은 붙인 TMDB와 달라도 표시·저장 200 / 등록 없음·철회는 null / guide_gen 장애는 null·200")
    void showsRegistrationTmdbId() {
      long titleId = fixtures.createTitle(show(1L, "다른 TMDB 작품", episodes(2)));
      OurAnime registered = fixtures.insertAnime(2);
      GuideGenJobFixtures.insertRegistrationSettings(
          guideGen(),
          registered.animeId(),
          "a.fandom.com",
          List.of("episode-summary"),
          false,
          null,
          null,
          FRIEREN_TMDB,
          "none");
      assertThat(suggestions(titleId, registered.animeId()).anime().registrationTmdbId())
          .isEqualTo(FRIEREN_TMDB);
      assertThat(save(titleId, registered.animeId(), List.of()).anime().registrationTmdbId())
          .isEqualTo(FRIEREN_TMDB);

      OurAnime withdrawn = fixtures.insertAnime(2);
      GuideGenJobFixtures.insertRegistrationSettings(
          guideGen(),
          withdrawn.animeId(),
          "a.fandom.com",
          List.of("episode-summary"),
          true,
          null,
          null,
          FRIEREN_TMDB,
          "none");
      assertThat(suggestions(titleId, withdrawn.animeId()).anime().registrationTmdbId()).isNull();
      assertThat(
              suggestions(titleId, fixtures.insertAnime(1).animeId()).anime().registrationTmdbId())
          .isNull();

      willThrow(new DataAccessResourceFailureException("guide_gen down"))
          .given(onboardingContractGateway)
          .findActiveRegistrationTmdbId(anyLong());
      assertThat(suggestions(titleId, registered.animeId()).anime().registrationTmdbId()).isNull();
      assertThat(save(titleId, registered.animeId(), List.of()).anime().registrationTmdbId())
          .isNull();
    }

    @Test
    @DisplayName("케이스 103 — 없는 animeId는 404 anime-not-found, 형식 위반은 400 invalid-query")
    void validatesAnimeId() {
      long titleId = fixtures.createTitle(frierenShow(2));

      assertFails(() -> suggestions(titleId, 999_999L), ErrorCode.ANIME_NOT_FOUND);
      assertFails(
          () -> titleService.suggestions(new EpisodeLinkSuggestionQuery(titleId, "abc")),
          ErrorCode.INVALID_QUERY);
    }
  }

  @Nested
  @DisplayName("연결 저장")
  class SaveLinks {

    @Test
    @DisplayName("케이스 104 — 한 줄을 바꿔 저장하면 그 값만 남고 목록에 없는 회차는 짝이 풀린다")
    void replacesAllLinks() {
      OurAnime anime = fixtures.insertAnime(5);
      long titleId = fixtures.createTitle(show(1L, "작품", episodes(5)));
      linkRange(titleId, anime, 1, 5, 0);

      CowatchTitleResult result =
          save(titleId, anime.animeId(), List.of(link(titleId, 1, anime.episode(3))));

      assertThat(result.episodes().getFirst().episodeId()).isEqualTo(anime.episode(3));
      assertThat(result.episodes().subList(1, 5))
          .allSatisfy(e -> assertThat(e.episodeId()).isNull());
      assertThat(lastAuditDetail()).contains("\"linkedCount\": 1").contains("\"changedCount\": 5");
    }

    @Test
    @DisplayName("케이스 105 — 본문에 같은 같이보기 회차나 같은 우리 회차가 두 번이면 409, 무변경")
    void rejectsDuplicatesInBody() {
      OurAnime anime = fixtures.insertAnime(3);
      long titleId = fixtures.createTitle(show(1L, "작품", episodes(3)));

      assertFails(
          () ->
              save(
                  titleId,
                  anime.animeId(),
                  List.of(link(titleId, 1, anime.episode(1)), link(titleId, 1, anime.episode(2)))),
          ErrorCode.EPISODE_LINK_CONFLICT);
      assertFails(
          () ->
              save(
                  titleId,
                  anime.animeId(),
                  List.of(link(titleId, 1, anime.episode(1)), link(titleId, 2, anime.episode(1)))),
          ErrorCode.EPISODE_LINK_CONFLICT);
      assertThat(fixtures.titleRow(titleId).get("anime_id")).isNull();
    }

    @Test
    @DisplayName("케이스 106 — 다른 같이보기 작품이 쓴 우리 회차는 사전 검사로 409")
    void rejectsEpisodesUsedElsewhere() {
      OurAnime anime = fixtures.insertAnime(3);
      long titleA = fixtures.createTitle(show(1L, "A", episodes(3)));
      linkRange(titleA, anime, 1, 1, 0);
      long titleB = fixtures.createTitle(show(2L, "B", episodes(3)));

      assertFails(
          () -> save(titleB, anime.animeId(), List.of(link(titleB, 1, anime.episode(1)))),
          ErrorCode.EPISODE_LINK_CONFLICT);
    }

    @Test
    @DisplayName("케이스 107 — 1화 ↔ 2화 맞바꾸기는 200, 위반 없음")
    void swapsPairs() {
      OurAnime anime = fixtures.insertAnime(2);
      long titleId = fixtures.createTitle(show(1L, "작품", episodes(2)));
      linkRange(titleId, anime, 1, 2, 0);

      CowatchTitleResult result =
          save(
              titleId,
              anime.animeId(),
              List.of(link(titleId, 1, anime.episode(2)), link(titleId, 2, anime.episode(1))));

      assertThat(result.episodes().get(0).episodeId()).isEqualTo(anime.episode(2));
      assertThat(result.episodes().get(1).episodeId()).isEqualTo(anime.episode(1));
    }

    @Test
    @DisplayName("케이스 108 — 다른 우리 작품으로 바꾸면 옛 짝이 전부 풀리고, {null, []}은 작품·회차 연결을 모두 비운다")
    void switchesAndDetachesAnime() {
      OurAnime first = fixtures.insertAnime(2);
      OurAnime second = fixtures.insertAnime(2);
      long titleId = fixtures.createTitle(show(1L, "작품", episodes(2)));
      linkRange(titleId, first, 1, 2, 0);

      CowatchTitleResult switched =
          save(titleId, second.animeId(), List.of(link(titleId, 1, second.episode(1))));
      assertThat(switched.anime().animeId()).isEqualTo(second.animeId());
      assertThat(switched.episodes().get(1).episodeId()).isNull();

      CowatchTitleResult detached = save(titleId, null, List.of());
      assertThat(detached.anime()).isNull();
      assertThat(detached.episodes()).allSatisfy(e -> assertThat(e.episodeId()).isNull());
    }

    @Test
    @DisplayName("케이스 109 — animeId null + links·다른 우리 작품 회차·남의 같이보기 회차·links 없음은 400, 무변경")
    void validatesBody() {
      OurAnime anime = fixtures.insertAnime(2);
      OurAnime otherAnime = fixtures.insertAnime(2);
      long titleId = fixtures.createTitle(show(1L, "작품", episodes(2)));
      long other = fixtures.createTitle(show(2L, "남", episodes(2)));

      assertFails(
          () -> save(titleId, null, List.of(link(titleId, 1, anime.episode(1)))),
          ErrorCode.INVALID_REQUEST);
      assertFails(
          () -> save(titleId, anime.animeId(), List.of(link(titleId, 1, otherAnime.episode(1)))),
          ErrorCode.INVALID_REQUEST);
      assertFails(
          () -> save(titleId, anime.animeId(), List.of(link(other, 1, anime.episode(1)))),
          ErrorCode.INVALID_REQUEST);
      assertFails(
          () ->
              titleService.saveEpisodeLinks(
                  new SaveEpisodeLinksCommand(titleId, anime.animeId(), null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      assertFails(
          () ->
              titleService.saveEpisodeLinks(
                  new SaveEpisodeLinksCommand(
                      titleId, anime.animeId(), List.of(new Link(null, anime.episode(1))), ACTOR)),
          ErrorCode.INVALID_REQUEST);
      assertThat(fixtures.titleRow(titleId).get("anime_id")).isNull();
    }

    @Test
    @DisplayName("케이스 110·111 — 공개 중에도 연결 저장 200, 같은 짝을 다시 저장하면 200·이력 없음")
    void savesWhilePublishedAndSkipsNoOp() {
      OurAnime anime = fixtures.insertAnime(2);
      long titleId = fixtures.createTitle(show(1L, "작품", episodes(2)));
      publish(titleId, true);
      List<Link> links = List.of(link(titleId, 1, anime.episode(1)));

      save(titleId, anime.animeId(), links);
      long after = auditCount();
      save(titleId, anime.animeId(), links);

      assertThat(auditCount()).isEqualTo(after);
    }
  }

  @Nested
  @DisplayName("목록")
  class ListTitles {

    @Test
    @DisplayName("케이스 115 — 같은 픽스처의 목록과 조회는 상태·개수가 같다")
    void listMatchesDetail() {
      long titleId = fixtures.defaultFrieren();

      CowatchTitlePageResult.Item item = list(null, null).items().getFirst();
      CowatchTitleResult detail = titleService.detail(titleId);

      assertThat(item.status()).isEqualTo(detail.status()).isEqualTo("INCOMPLETE");
      assertThat(item.episodeCount()).isEqualTo(detail.episodes().size());
      assertThat(item.linkCount())
          .isEqualTo(detail.episodes().stream().filter(e -> e.netflixVideoId() != null).count())
          .isEqualTo(36);
      assertThat(item.runtimeCount()).isEqualTo(38);
    }

    @Test
    @DisplayName("케이스 116 — 지운 작품은 빠지고 created_at 내림, 같은 시각이면 id 내림")
    void ordersByRecentlyAdded() {
      long[] ids = new long[6];
      for (int i = 0; i < 6; i++) {
        ids[i] = fixtures.createTitle(show(100L + i, "작품 " + i, episodes(1)));
      }
      setCreatedAt(ids[0], "2026-09-01T00:00:00Z");
      setCreatedAt(ids[1], "2026-09-03T00:00:00Z");
      setCreatedAt(ids[2], "2026-09-03T00:00:00Z");
      setCreatedAt(ids[3], "2026-09-02T00:00:00Z");
      setCreatedAt(ids[4], "2026-09-05T00:00:00Z");
      setCreatedAt(ids[5], "2026-09-06T00:00:00Z");
      titleService.delete(new DeleteCowatchTitleCommand(ids[5], ACTOR));

      assertThat(list(null, null).items())
          .extracting(CowatchTitlePageResult.Item::cowatchTitleId)
          .containsExactly(ids[4], ids[2], ids[1], ids[3], ids[0]);
    }

    @Test
    @DisplayName("케이스 117·118 — 정규화 검색(프리렌·frieren·장송의 프리렌·FRIEREN!), 「!!!」는 전부, 101자는 400")
    void searchesByNormalizedTitle() {
      long frieren = fixtures.createTitle(frierenShow(1));
      long other = fixtures.createTitle(show(1L, "다른 작품", episodes(1)));

      for (String query : List.of("프리렌", "frieren", "장송의 프리렌", "FRIEREN!")) {
        assertThat(list(query, null).items())
            .as(query)
            .extracting(CowatchTitlePageResult.Item::cowatchTitleId)
            .containsExactly(frieren);
      }
      assertThat(list("!!!", null).items()).hasSize(2);
      assertThat(list("  ", null).items()).hasSize(2);
      assertFails(() -> list("가".repeat(101), null), ErrorCode.INVALID_QUERY);
      assertThat(other).isNotEqualTo(frieren);
    }

    @Test
    @DisplayName("케이스 119 — 상태 거르기는 누락만·totalCount = 거른 수, typo는 400")
    void filtersByStatus() {
      fixtures.defaultFrieren();
      long complete = fixtures.createTitle(show(1L, "완성", episodes(1)));
      fixtures.attach(complete, netflix(81_000_001L, "완성", List.of(81_799_001L)), "MANUAL");

      CowatchTitlePageResult incomplete = list(null, "INCOMPLETE");
      assertThat(incomplete.items()).hasSize(1);
      assertThat(incomplete.totalCount()).isEqualTo(1);
      assertThat(list(null, "OK").items())
          .extracting(CowatchTitlePageResult.Item::cowatchTitleId)
          .containsExactly(complete);
      assertFails(() -> list(null, "typo"), ErrorCode.INVALID_QUERY);
    }

    @Test
    @DisplayName("케이스 120 — page 0·abc·size 0·201은 400, 범위 밖 page는 200 빈 items + totalCount")
    void pagesResults() {
      fixtures.createTitle(frierenShow(1));
      for (String[] bad :
          List.of(
              new String[] {"0", null},
              new String[] {"abc", null},
              new String[] {null, "0"},
              new String[] {null, "201"})) {
        assertFails(
            () -> titleService.list(new CowatchTitlePageQuery(null, null, null, bad[0], bad[1])),
            ErrorCode.INVALID_QUERY);
      }
      CowatchTitlePageResult outOfRange =
          titleService.list(new CowatchTitlePageQuery(null, null, null, "5", "20"));
      assertThat(outOfRange.items()).isEmpty();
      assertThat(outOfRange.totalCount()).isEqualTo(1);
      assertThat(outOfRange.page()).isEqualTo(5);
    }

    @Test
    @DisplayName("케이스 121 — animeLink는 미연결 null·연결 값, netflixFoundBy는 붙인 순·중복·뗀 작품 없이")
    void showsListFields() {
      long titleId = fixtures.createTitle(frierenShow(4));
      attachAs(titleId, FRIEREN_NETFLIX, videos(1, 1), "WIKIDATA");
      attachAs(titleId, 81_726_715L, videos(2, 2), "MANUAL");
      attachAs(titleId, 81_726_716L, videos(3, 3), "WIKIDATA");
      attachAs(titleId, 81_726_717L, videos(4, 4), "WIKIDATA");
      titleService.detach(new DetachNetflixTitleCommand(titleId, 81_726_716L, ACTOR));
      long unlinked = fixtures.createTitle(show(1L, "미연결", episodes(1)));
      OurAnime anime = fixtures.insertAnime(4);
      linkRange(titleId, anime, 1, 3, 0);

      Map<Long, CowatchTitlePageResult.Item> byId = new java.util.HashMap<>();
      list(null, null).items().forEach(item -> byId.put(item.cowatchTitleId(), item));

      assertThat(byId.get(titleId).netflixFoundBy()).containsExactly("WIKIDATA", "MANUAL");
      assertThat(byId.get(titleId).animeLink().animeId()).isEqualTo(anime.animeId());
      assertThat(byId.get(titleId).animeLink().linkedCount()).isEqualTo(3);
      assertThat(byId.get(unlinked).animeLink()).isNull();
      assertThat(byId.get(unlinked).netflixFoundBy()).isEmpty();
    }
  }

  @Nested
  @DisplayName("공개·삭제")
  class PublishAndDelete {

    @Test
    @DisplayName("케이스 123 — 기본 픽스처를 켜면 unselectableEpisodes [25 GONE, 26 NO_LINK]")
    void listsUnselectableEpisodes() {
      long titleId = fixtures.defaultFrieren();

      PublicationResult result = publish(titleId, true);

      assertThat(result.result().published()).isTrue();
      assertThat(result.unselectableEpisodes())
          .extracting(
              u ->
                  u.cumulativeNumber()
                      + ":"
                      + u.seasonNumber()
                      + ":"
                      + u.episodeNumber()
                      + ":"
                      + u.reason())
          .containsExactly("25:1:25:GONE", "26:1:26:NO_LINK");
      assertThat(result.unselectableEpisodes().getFirst().cowatchEpisodeId())
          .isEqualTo(fixtures.episodeId(titleId, 25));
    }

    @Test
    @DisplayName("케이스 124 — 러닝타임만 빈 회차는 목록에 없고, TMDB에서 빠진 빈 회차는 NO_LINK")
    void reasonRules() {
      long titleId = fixtures.linkedFrieren();
      fixtures.execute(
          "UPDATE cowatch_episode SET runtime_sec = NULL, runtime_source = NULL WHERE cumulative_number = 3",
          Map.of());
      fixtures.execute(
          """
          UPDATE cowatch_episode SET tmdb_missing = true, netflix_video_id = NULL,
                 netflix_title_ref = NULL, link_source = NULL WHERE cumulative_number = 38
          """,
          Map.of());

      assertThat(publish(titleId, true).unselectableEpisodes())
          .extracting(u -> u.cumulativeNumber() + ":" + u.reason())
          .containsExactly("38:NO_LINK");
    }

    @Test
    @DisplayName("케이스 125·126 — 링크 0개·수집 실패·우리 작품 없음이어도 켜기 200, 끄기는 []")
    void publishesWithoutConditions() {
      long titleId = fixtures.createTitle(frierenShow(2));
      fixtures.execute(
          "UPDATE cowatch_title SET last_error_stage = 'TMDB', last_error_code = 'tmdb-unavailable' WHERE id = :id",
          Map.of("id", titleId));

      PublicationResult on = publish(titleId, true);
      assertThat(on.result().published()).isTrue();
      assertThat(on.unselectableEpisodes()).hasSize(2);

      PublicationResult off = publish(titleId, false);
      assertThat(off.result().published()).isFalse();
      assertThat(off.unselectableEpisodes()).isEmpty();
    }

    @Test
    @DisplayName("케이스 127 — 이미 켠 작품을 다시 켜면 200, 이력 없음")
    void skipsSameValue() {
      long titleId = fixtures.createTitle(frierenShow(2));
      publish(titleId, true);
      long before = auditCount();

      publish(titleId, true);

      assertThat(auditCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("케이스 129 — 공개 중 삭제는 409 cowatch-title-published, 무변경")
    void rejectsDeletingPublished() {
      long titleId = fixtures.createTitle(frierenShow(2));
      publish(titleId, true);

      assertFails(
          () -> titleService.delete(new DeleteCowatchTitleCommand(titleId, ACTOR)),
          ErrorCode.COWATCH_TITLE_PUBLISHED);
      assertThat(fixtures.titleRow(titleId).get("deleted_at")).isNull();
    }

    @Test
    @DisplayName("케이스 130·131 — 삭제는 작품·붙은 작품·회차 deleted_at, 링크·연결·커버 값 유지. 그 뒤 조회·쓰기·두 번째 삭제는 404")
    void softDeletesTitle() {
      long titleId = fixtures.linkedFrieren();
      OurAnime anime = fixtures.insertAnime(38);
      linkRange(titleId, anime, 1, 2, 0);
      fixtures.execute(
          "UPDATE cowatch_title SET cover_asset_key = 'cowatch-cover/1/cover.x.img' WHERE id = :id",
          Map.of("id", titleId));

      titleService.delete(new DeleteCowatchTitleCommand(titleId, ACTOR));

      Map<String, Object> title = fixtures.titleRow(titleId);
      assertThat(title.get("deleted_at")).isNotNull();
      assertThat(title.get("cover_asset_key")).isEqualTo("cowatch-cover/1/cover.x.img");
      assertThat(title.get("anime_id")).isEqualTo(anime.animeId());
      assertThat(
              cowatchDb
                  .sql("SELECT count(*) FROM cowatch_episode WHERE deleted_at IS NULL")
                  .query(Long.class)
                  .single())
          .isZero();
      assertThat(
              cowatchDb
                  .sql(
                      "SELECT count(*) FROM cowatch_episode"
                          + " WHERE netflix_video_id IS NOT NULL AND episode_id IS NOT NULL")
                  .query(Long.class)
                  .single())
          .as("링크·연결 값은 남는다")
          .isEqualTo(2);
      assertThat(
              cowatchDb
                  .sql("SELECT count(*) FROM cowatch_netflix_title WHERE deleted_at IS NULL")
                  .query(Long.class)
                  .single())
          .isZero();

      assertFails(() -> titleService.detail(titleId), ErrorCode.COWATCH_TITLE_NOT_FOUND);
      assertFails(() -> publish(titleId, false), ErrorCode.COWATCH_TITLE_NOT_FOUND);
      assertFails(
          () -> titleService.delete(new DeleteCowatchTitleCommand(titleId, ACTOR)),
          ErrorCode.COWATCH_TITLE_NOT_FOUND);
    }
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  private EpisodeLinkSuggestionsResult suggestions(long titleId, long animeId) {
    return titleService.suggestions(
        new EpisodeLinkSuggestionQuery(titleId, String.valueOf(animeId)));
  }

  private CowatchTitleResult save(long titleId, Long animeId, List<Link> links) {
    return titleService.saveEpisodeLinks(
        new SaveEpisodeLinksCommand(titleId, animeId, links, ACTOR));
  }

  private Link link(long titleId, int cumulative, long ourEpisodeId) {
    return new Link(fixtures.episodeId(titleId, cumulative), ourEpisodeId);
  }

  /** 같이보기 {@code from..to}화를 우리 (offset + k)화에 잇는다. */
  private void linkRange(long titleId, OurAnime anime, int from, int to, int offset) {
    List<Link> links = new ArrayList<>();
    for (int k = from; k <= to; k++) {
      links.add(link(titleId, k, anime.episode(offset + k)));
    }
    save(titleId, anime.animeId(), links);
  }

  private PublicationResult publish(long titleId, boolean published) {
    return titleService.changePublication(
        new ChangePublicationCommand(titleId, BooleanNode.valueOf(published), ACTOR));
  }

  private CowatchTitlePageResult list(String query, String status) {
    return titleService.list(new CowatchTitlePageQuery(query, status, null, null, null));
  }

  private void attachAs(long titleId, long netflixId, List<Long> ids, String foundBy) {
    fixtures.attach(titleId, netflix(netflixId, "넷플릭스", ids), foundBy);
  }

  private void setCreatedAt(long titleId, String at) {
    fixtures.execute(
        "UPDATE cowatch_title SET created_at = CAST(:at AS timestamptz) WHERE id = :id",
        Map.of("id", titleId, "at", at));
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }

  private String lastAuditDetail() {
    return adminDb
        .sql("SELECT detail::text FROM admin_audit_log ORDER BY id DESC LIMIT 1")
        .query(String.class)
        .single();
  }

  private static List<ShowEpisode> episodes(int count) {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int n = 1; n <= count; n++) {
      episodes.add(CowatchFixtures.episode(1, n, LocalDate.of(2024, 1, 1).plusWeeks(n - 1), 24));
    }
    return episodes;
  }
}
