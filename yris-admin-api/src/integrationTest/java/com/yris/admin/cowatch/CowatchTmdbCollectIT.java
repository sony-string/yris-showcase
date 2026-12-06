package com.yris.admin.cowatch;

import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_TMDB;
import static com.yris.admin.cowatch.CowatchFixtures.PONYO_RELEASE;
import static com.yris.admin.cowatch.CowatchFixtures.PONYO_TMDB;
import static com.yris.admin.cowatch.CowatchFixtures.episode;
import static com.yris.admin.cowatch.CowatchFixtures.frierenShow;
import static com.yris.admin.cowatch.CowatchFixtures.netflix;
import static com.yris.admin.cowatch.CowatchFixtures.ponyoMovie;
import static com.yris.admin.cowatch.CowatchFixtures.videos;
import static com.yris.admin.cowatch.CowatchFixtures.withEpisodes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.dto.interdomain.command.CreateCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTmdbCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand;
import com.yris.admin.cowatch.dto.interdomain.command.UpdateRuntimeCommand;
import com.yris.admin.cowatch.dto.interdomain.query.TmdbCandidateQuery;
import com.yris.admin.cowatch.dto.interdomain.query.TmdbPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbBackdropsResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbCandidatesResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbPreviewResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbRefreshResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.TmdbTitleKey;
import com.yris.admin.cowatch.service.TmdbTvClient;
import com.yris.admin.cowatch.service.TmdbTvClient.SearchItem;
import com.yris.admin.cowatch.service.TmdbTvClient.Show;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import com.yris.admin.cowatch.service.WikidataClient.NetflixPairs;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.IntNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * TMDB 쪽 흐름 — 후보·미리보기·작품 추가·다시 받기와 §5.2 병합, 영화·배경 목록(SPEC §4 케이스 17~42, 157,
 * 168~172·174·179·180·182).
 *
 * <p>TMDB 클라이언트는 가짜다. 호출 모양(시즌 20개씩 붙여 받기)은 단위 테스트가 본다.
 */
class CowatchTmdbCollectIT extends CowatchIntegrationTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 9, 29);

  @Nested
  @DisplayName("후보·미리보기")
  class CandidatesAndPreview {

    @Test
    @DisplayName("케이스 17 — 저장된 작품은 savedCowatchTitleId, 지운 작품은 null")
    void marksSavedTitles() {
      long titleId = fixtures.createTitle(frierenShow(38));
      given(tmdbTvClient.searchByName(eq(TitleKind.TV), eq("프리렌"), any()))
          .willReturn(
              List.of(
                  new SearchItem(
                      FRIEREN_TMDB, TitleKind.TV, "장송의 프리렌", "葬送のフリーレン", "2023-09-29", 50.0)));
      given(wikidataClient.netflixIdsByTmdb(any(), any()))
          .willReturn(
              new NetflixPairs(
                  Map.of(TmdbTitleKey.tv(FRIEREN_TMDB), List.of(81_726_714L)), NetflixPairs.OK));

      assertThat(collectService.tmdbCandidates(new TmdbCandidateQuery("프리렌")).items().getFirst())
          .satisfies(item -> assertThat(item.savedCowatchTitleId()).isEqualTo(titleId));

      titleService.delete(new DeleteCowatchTitleCommand(titleId, ACTOR));
      assertThat(collectService.tmdbCandidates(new TmdbCandidateQuery("프리렌")).items().getFirst())
          .satisfies(item -> assertThat(item.savedCowatchTitleId()).isNull());
    }

    @Test
    @DisplayName("케이스 18 — 미리보기: 38화, 특별편 26, 26분 → 1,680초, DB 쓰기 없음")
    void previewsWithoutWriting() {
      fixtures.stubShow(frierenShow(38));

      TmdbPreviewResult preview = collectService.tmdbPreview(new TmdbPreviewQuery("209867", null));

      assertThat(preview.episodes()).hasSize(38);
      assertThat(preview.specialsSkipped()).isEqualTo(26);
      assertThat(preview.upcomingSkipped()).isZero();
      assertThat(preview.episodes().getFirst().runtimeSec()).isEqualTo(1_680);
      assertThat(preview.episodes().getFirst().tmdbRuntimeMin()).isEqualTo(26);
      assertThat(preview.episodes().getLast().cumulativeNumber()).isEqualTo(38);
      assertThat(count("SELECT count(*) FROM cowatch_title")).isZero();
      assertThat(count("SELECT count(*) FROM cowatch_episode")).isZero();
    }

    @Test
    @DisplayName("케이스 21 — TMDB에 없는 작품은 미리보기·추가 모두 404 not-found, 작품·이력 없음")
    void reportsMissingTmdbTitle() {
      given(tmdbTvClient.fetchShow(anyLong(), any()))
          .willThrow(CowatchException.tmdbTitleNotFound(999_999L));

      assertFails(
          () -> collectService.tmdbPreview(new TmdbPreviewQuery("999999", null)),
          ErrorCode.NOT_FOUND);
      assertFails(() -> create(999_999L), ErrorCode.NOT_FOUND);

      assertThat(count("SELECT count(*) FROM cowatch_title")).isZero();
      assertThat(auditCount()).isZero();
    }
  }

  @Nested
  @DisplayName("작품 추가")
  class Create {

    @Test
    @DisplayName("케이스 23 — 38행·통산 1~38·출처 TMDB·작품명 한영·수집 시각·이력 create 1줄")
    void createsSkeleton() {
      fixtures.stubShow(frierenShow(38));

      CowatchTitleResult result = create(FRIEREN_TMDB);

      assertThat(result.cowatchTitleId()).isPositive();
      assertThat(result.episodes()).hasSize(38);
      assertThat(result.episodes())
          .extracting(CowatchTitleResult.Episode::cumulativeNumber)
          .containsExactlyElementsOf(
              java.util.stream.IntStream.rangeClosed(1, 38).boxed().toList());
      assertThat(result.episodes())
          .allSatisfy(e -> assertThat(e.runtimeSource()).isEqualTo("TMDB"));
      assertThat(result.titleKo()).isEqualTo("장송의 프리렌");
      assertThat(result.titleEn()).isEqualTo("Frieren: Beyond Journey's End");
      assertThat(result.lastCollectedAt()).isEqualTo(NOW);
      assertThat(result.lastCollectedBy()).isEqualTo(ACTOR);
      assertThat(result.status()).as("링크가 아직 없다").isEqualTo("INCOMPLETE");
      assertThat(count("SELECT count(*) FROM cowatch_episode")).isEqualTo(38);

      assertThat(auditCount()).isEqualTo(1);
      Map<String, Object> audit = adminDb.sql("SELECT * FROM admin_audit_log").query().singleRow();
      assertThat(audit.get("action")).isEqualTo("cowatch_title.create");
      assertThat(audit.get("target_id")).isEqualTo(result.cowatchTitleId());
      assertThat(audit.get("target_label")).isEqualTo("장송의 프리렌");
      assertThat(String.valueOf(audit.get("detail")))
          .contains("\"tmdbId\": 209867")
          .contains("\"episodeCount\": 38")
          .contains("\"specialsSkipped\": 26");
    }

    @Test
    @DisplayName("케이스 24 — 같은 TMDB 두 번이면 409 + cowatchTitleId, 두 번째는 TMDB를 부르지 않는다")
    void rejectsDuplicateBeforeCallingTmdb() {
      fixtures.stubShow(frierenShow(38));
      long first = create(FRIEREN_TMDB).cowatchTitleId();

      assertThatThrownBy(() -> create(FRIEREN_TMDB))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception -> {
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COWATCH_TITLE_EXISTS);
                assertThat(exception.getProperties()).containsEntry("cowatchTitleId", first);
              });
      then(tmdbTvClient).should(times(1)).fetchShow(eq(FRIEREN_TMDB), any());
    }

    @Test
    @DisplayName("케이스 26 — 지운 작품의 TMDB는 새 ID로 다시 추가된다")
    void recreatesAfterDelete() {
      fixtures.stubShow(frierenShow(38));
      long first = create(FRIEREN_TMDB).cowatchTitleId();
      titleService.delete(new DeleteCowatchTitleCommand(first, ACTOR));

      long second = create(FRIEREN_TMDB).cowatchTitleId();

      assertThat(second).isNotEqualTo(first);
    }

    @Test
    @DisplayName("케이스 27 — 추가 중 TMDB 5xx면 502, 작품 없음, 실패 줄(target_id null, 표지 TMDB 209867)")
    void recordsFailedCreate() {
      given(tmdbTvClient.fetchShow(anyLong(), any()))
          .willThrow(CowatchException.tmdbUnavailable("TMDB tv/209867 returned 503"));

      assertFails(() -> create(FRIEREN_TMDB), ErrorCode.TMDB_UNAVAILABLE);

      assertThat(count("SELECT count(*) FROM cowatch_title")).isZero();
      Map<String, Object> audit = adminDb.sql("SELECT * FROM admin_audit_log").query().singleRow();
      assertThat(audit.get("action")).isEqualTo("cowatch_title.create");
      assertThat(audit.get("target_id")).isNull();
      assertThat(audit.get("target_label")).isEqualTo("TMDB 209867");
      assertThat(String.valueOf(audit.get("detail")))
          .contains("\"outcome\": \"FAILED\"")
          .contains("\"stage\": \"TMDB\"")
          .contains("\"code\": \"tmdb-unavailable\"")
          .contains("\"tmdbId\": 209867");
    }

    @Test
    @DisplayName("케이스 28 — TMDB 분이 없거나 0인 회차는 러닝타임·출처가 null이고 작품은 INCOMPLETE")
    void leavesRuntimeEmptyWithoutMinutes() {
      List<ShowEpisode> episodes = new ArrayList<>(frierenShow(3).episodes());
      episodes.set(1, episode(1, 2, CowatchFixtures.FRIEREN_FIRST_AIR.plusWeeks(1), null));
      episodes.set(2, episode(1, 3, CowatchFixtures.FRIEREN_FIRST_AIR.plusWeeks(2), 0));
      fixtures.stubShow(withEpisodes(frierenShow(3), episodes));

      CowatchTitleResult result = create(FRIEREN_TMDB);

      assertThat(result.episodes().get(1))
          .satisfies(
              e -> {
                assertThat(e.tmdbRuntimeMin()).isNull();
                assertThat(e.runtimeSec()).isNull();
                assertThat(e.runtimeSource()).isNull();
              });
      assertThat(result.episodes().get(2).runtimeSec()).isNull();
      assertThat(result.status()).isEqualTo("INCOMPLETE");
    }

    @Test
    @DisplayName(
        "케이스 30 — 모든 회차가 방영 전이면 행 0, upcomingSkipped, 붙은 OTT가 없어 INCOMPLETE(SPEC-FDH-409-admin §5.4·§8)")
    void savesNothingWhenNothingAired() {
      fixtures.stubShow(
          withEpisodes(
              frierenShow(0),
              List.of(episode(1, 1, TODAY.plusDays(1), 24), episode(1, 2, null, 24))));

      CowatchTitleResult result = create(FRIEREN_TMDB);

      assertThat(result.episodes()).isEmpty();
      assertThat(result.upcomingSkipped()).isEqualTo(2);
      assertThat(result.status()).isEqualTo("INCOMPLETE");
    }
  }

  @Nested
  @DisplayName("다시 받기")
  class Refresh {

    @Test
    @DisplayName("케이스 32·42 — 방영 뒤 다시 받기: 25화 추가(통산 25), 링크·연결·수동 값 그대로, 새 회차는 미연결")
    void addsNewlyAiredEpisode() {
      List<ShowEpisode> episodes = new ArrayList<>(frierenShow(24).episodes());
      episodes.add(episode(1, 25, LocalDate.of(2026, 10, 1), 26));
      Show show = withEpisodes(frierenShow(24), episodes);
      long titleId = fixtures.createTitle(show);
      fixtures.attach(titleId, netflix(81_726_714L, "장송의 프리렌", videos(1, 24)), "WIKIDATA");
      titleService.updateRuntime(
          new UpdateRuntimeCommand(
              titleId, fixtures.episodeId(titleId, 1), IntNode.valueOf(1_700), ACTOR));
      CowatchFixtures.OurAnime anime = fixtures.insertAnime(30);
      titleService.saveEpisodeLinks(
          new SaveEpisodeLinksCommand(
              titleId,
              anime.animeId(),
              List.of(
                  new SaveEpisodeLinksCommand.Link(
                      fixtures.episodeId(titleId, 1), anime.episode(1))),
              ACTOR));
      assertThat(fixtures.titleRow(titleId).get("upcoming_skipped")).isEqualTo(1);

      testClock().setInstant(OffsetDateTime.parse("2026-10-01T00:00:00+09:00").toInstant());
      TmdbRefreshResult refreshed = refresh(titleId);

      assertThat(refreshed.summary().added()).containsExactly(25);
      assertThat(refreshed.result().episodes()).hasSize(25);
      CowatchTitleResult.Episode added = refreshed.result().episodes().getLast();
      assertThat(added.cumulativeNumber()).isEqualTo(25);
      assertThat(added.episodeId()).as("케이스 42 — 새 회차는 미연결").isNull();
      CowatchTitleResult.Episode first = refreshed.result().episodes().getFirst();
      assertThat(first.runtimeSec()).isEqualTo(1_700);
      assertThat(first.runtimeSource()).isEqualTo("MANUAL");
      assertThat(first.netflixVideoId()).isEqualTo(CowatchFixtures.video(1));
      assertThat(first.episodeId()).isEqualTo(anime.episode(1));
      assertThat(refreshed.result().upcomingSkipped()).isZero();
    }

    @Test
    @DisplayName("케이스 33 — 수동 러닝타임은 TMDB 분이 바뀌어도 그대로, 다른 회차는 새 값")
    void keepsManualRuntime() {
      long titleId = fixtures.createTitle(frierenShow(3));
      titleService.updateRuntime(
          new UpdateRuntimeCommand(
              titleId, fixtures.episodeId(titleId, 1), IntNode.valueOf(1_700), ACTOR));
      List<ShowEpisode> longer =
          frierenShow(3).episodes().stream()
              .map(e -> episode(e.seasonNumber(), e.episodeNumber(), e.airDate(), 27))
              .toList();
      fixtures.stubShow(withEpisodes(frierenShow(3), longer));

      CowatchTitleResult result = refresh(titleId).result();

      assertThat(result.episodes().get(0).runtimeSec()).isEqualTo(1_700);
      assertThat(result.episodes().get(0).runtimeSource()).isEqualTo("MANUAL");
      assertThat(result.episodes().get(1).runtimeSec()).isEqualTo(1_740);
      assertThat(result.episodes().get(2).runtimeSec()).isEqualTo(1_740);
    }

    @Test
    @DisplayName("케이스 34 — 38화가 TMDB에서 빠지면 표시만 하고 링크 유지, 다시 나오면 풀림")
    void marksAndReturnsMissingEpisode() {
      long titleId = fixtures.linkedFrieren();
      fixtures.stubShow(frierenShow(37));

      TmdbRefreshResult missing = refresh(titleId);

      assertThat(missing.summary().tmdbMissing()).containsExactly(38);
      CowatchTitleResult.Episode last = missing.result().episodes().getLast();
      assertThat(last.tmdbMissing()).isTrue();
      assertThat(last.netflixVideoId()).isEqualTo(CowatchFixtures.video(38));

      fixtures.stubShow(frierenShow(38));
      TmdbRefreshResult returned = refresh(titleId);

      assertThat(returned.summary().returned()).containsExactly(38);
      assertThat(returned.result().episodes().getLast().tmdbMissing()).isFalse();
    }

    @Test
    @DisplayName("케이스 35 — 1시즌 끝에 회차가 늘면 뒤 행 통산 +1, 회차 ID 그대로, 500 없음")
    void renumbersWhenSeasonGrows() {
      List<ShowEpisode> episodes = new ArrayList<>();
      for (int n = 1; n <= 28; n++) {
        episodes.add(episode(1, n, CowatchFixtures.FRIEREN_FIRST_AIR.plusWeeks(n - 1), 24));
      }
      for (int n = 1; n <= 10; n++) {
        episodes.add(episode(2, n, LocalDate.of(2025, 1, 1).plusWeeks(n - 1), 24));
      }
      long titleId = fixtures.createTitle(withEpisodes(frierenShow(0), episodes));
      long season2First = fixtures.episodeId(titleId, 29);

      List<ShowEpisode> grown = new ArrayList<>(episodes);
      grown.add(28, episode(1, 29, LocalDate.of(2024, 5, 1), 24));
      fixtures.stubShow(withEpisodes(frierenShow(0), grown));

      TmdbRefreshResult refreshed = refresh(titleId);

      assertThat(refreshed.summary().added()).containsExactly(29);
      assertThat(fixtures.episodeId(titleId, 30)).isEqualTo(season2First);
      assertThat(refreshed.result().episodes()).hasSize(39);
    }

    @Test
    @DisplayName("케이스 37 — TMDB 작품명·방영 전 수가 바뀌면 새 값")
    void refreshesTitleNames() {
      long titleId = fixtures.createTitle(frierenShow(3));
      List<ShowEpisode> withUpcoming = new ArrayList<>(frierenShow(3).episodes());
      withUpcoming.add(episode(1, 4, TODAY.plusDays(3), 26));
      withUpcoming.add(episode(1, 5, TODAY.plusDays(10), 26));
      fixtures.stubShow(
          new Show(FRIEREN_TMDB, "장송의 프리렌 2", "Frieren 2", "葬送のフリーレン", "ja", withUpcoming, 26));

      TmdbRefreshResult refreshed = refresh(titleId);

      assertThat(refreshed.result().titleKo()).isEqualTo("장송의 프리렌 2");
      assertThat(refreshed.result().titleEn()).isEqualTo("Frieren 2");
      assertThat(refreshed.result().upcomingSkipped()).isEqualTo(2);
    }

    @Test
    @DisplayName("케이스 29c — 영어 이름이 NULL로 저장된 라틴 문자 원제 작품은 다시 받기로 영어 이름이 채워지고 이력에 남는다(SD-39)")
    void fillsLatinOriginalEnglishNameOnRefresh() {
      Show sakamoto =
          new Show(
              207_332L,
              "사카모토 데이즈",
              "SAKAMOTO DAYS",
              "SAKAMOTO DAYS",
              "ja",
              List.of(episode(1, 1, LocalDate.of(2025, 1, 11), 24)),
              0);
      long titleId = fixtures.createTitle(sakamoto);
      assertThat(titleService.detail(titleId).titleEn())
          .as("작품 추가도 영어 이름을 둔다")
          .isEqualTo("SAKAMOTO DAYS");
      fixtures.execute(
          "UPDATE cowatch_title SET title_en = NULL WHERE id = :id", Map.of("id", titleId));

      TmdbRefreshResult refreshed = refresh(titleId);

      assertThat(refreshed.result().titleKo()).isEqualTo("사카모토 데이즈");
      assertThat(refreshed.result().titleEn()).isEqualTo("SAKAMOTO DAYS");
      Map<String, Object> change =
          adminDb
              .sql(
                  """
                  SELECT action, detail #>> '{titleEn,to}' AS to_en,
                         jsonb_typeof(detail #> '{titleEn,from}') AS from_type
                    FROM admin_audit_log ORDER BY id DESC LIMIT 1
                  """)
              .query()
              .singleRow();
      assertThat(change.get("action")).isEqualTo("cowatch_title.tmdb_refresh");
      assertThat(change.get("to_en")).isEqualTo("SAKAMOTO DAYS");
      assertThat(change.get("from_type")).isEqualTo("null");
    }

    @Test
    @DisplayName("케이스 38 — 저장된 회차의 방영일이 미래·null로 바뀌면 행 유지·방영일만 바뀜")
    void keepsRowsWhenAirDateMoves() {
      long titleId = fixtures.linkedFrieren();
      List<ShowEpisode> moved = new ArrayList<>(frierenShow(38).episodes());
      moved.set(36, episode(1, 37, TODAY.plusDays(30), 26));
      moved.set(37, episode(1, 38, null, 26));
      fixtures.stubShow(withEpisodes(frierenShow(38), moved));

      CowatchTitleResult result = refresh(titleId).result();

      assertThat(result.episodes()).hasSize(38);
      assertThat(result.episodes().get(36).airDate()).isEqualTo(TODAY.plusDays(30));
      assertThat(result.episodes().get(37).airDate()).isNull();
      assertThat(result.episodes().get(37).netflixVideoId()).isEqualTo(CowatchFixtures.video(38));
    }

    @Test
    @DisplayName(
        "케이스 39 — 다시 받기 실패: 502, lastError {TMDB, tmdb-unavailable}, 수집 시각 갱신, 회차 그대로, 실패 줄")
    void recordsRefreshFailure() {
      long titleId = fixtures.createTitle(frierenShow(3));
      testClock().advance(Duration.ofHours(1));
      given(tmdbTvClient.fetchShow(anyLong(), any()))
          .willThrow(CowatchException.tmdbUnavailable("TMDB tv/209867 returned 503"));

      assertFails(() -> refresh(titleId), ErrorCode.TMDB_UNAVAILABLE);

      CowatchTitleResult result = titleService.detail(titleId);
      assertThat(result.lastError().stage()).isEqualTo("TMDB");
      assertThat(result.lastError().code()).isEqualTo("tmdb-unavailable");
      assertThat(result.lastError().at()).isEqualTo(NOW.plus(Duration.ofHours(1)));
      assertThat(result.lastCollectedAt()).isEqualTo(NOW.plus(Duration.ofHours(1)));
      assertThat(result.status()).isEqualTo("FAILED");
      assertThat(result.episodes()).hasSize(3);
      assertThat(lastAuditDetail())
          .contains("\"outcome\": \"FAILED\"")
          .contains("\"stage\": \"TMDB\"");
    }

    @Test
    @DisplayName("케이스 40 — 다시 받기 때 TMDB 404는 502 tmdb-unavailable, 진단에 404")
    void treatsGoneTmdbTitleAsUnavailable() {
      long titleId = fixtures.createTitle(frierenShow(3));
      given(tmdbTvClient.fetchShow(anyLong(), any()))
          .willThrow(CowatchException.tmdbTitleNotFound(FRIEREN_TMDB));

      assertFails(() -> refresh(titleId), ErrorCode.TMDB_UNAVAILABLE);

      CowatchTitleResult result = titleService.detail(titleId);
      assertThat(result.lastError().code()).isEqualTo("tmdb-unavailable");
      assertThat(result.lastError().message()).contains("404");
    }

    @Test
    @DisplayName("케이스 41 — 넷플릭스 실패 상태에서 다시 받기가 성공하면 lastError가 비워진다")
    void clearsPreviousFailure() {
      long titleId = fixtures.createTitle(frierenShow(3));
      fixtures.execute(
          """
          UPDATE cowatch_title SET last_error_stage = 'NETFLIX', last_error_code = 'netflix-changed',
                 last_error_message = 'stale' WHERE id = :id
          """,
          Map.of("id", titleId));

      CowatchTitleResult result = refresh(titleId).result();

      assertThat(result.lastError()).isNull();
      assertThat(result.status()).isNotEqualTo("FAILED");
    }

    @Test
    @DisplayName("케이스 157 — 가짜 시계로 45초를 넘기면 504, 회차 쓰기 없음, lastError collect-timeout")
    void timesOutAfterDeadline() {
      long titleId = fixtures.createTitle(frierenShow(3));
      willAnswer(
              invocation -> {
                testClock().advance(Duration.ofSeconds(46));
                return frierenShow(5);
              })
          .given(tmdbTvClient)
          .fetchShow(anyLong(), any());

      assertFails(() -> refresh(titleId), ErrorCode.COLLECT_TIMEOUT);

      assertThat(count("SELECT count(*) FROM cowatch_episode")).isEqualTo(3);
      assertThat(titleService.detail(titleId).lastError().code()).isEqualTo("collect-timeout");
    }

    @Test
    @DisplayName("케이스 157 — 작품 추가도 마감을 넘기면 504, 작품 없음")
    void createTimesOut() {
      willAnswer(
              invocation -> {
                testClock().advance(Duration.ofSeconds(46));
                return frierenShow(3);
              })
          .given(tmdbTvClient)
          .fetchShow(anyLong(), any());

      assertFails(() -> create(FRIEREN_TMDB), ErrorCode.COLLECT_TIMEOUT);

      assertThat(count("SELECT count(*) FROM cowatch_title")).isZero();
      then(tmdbTvClient).should(never()).searchByName(any(), any(), any());
    }
  }

  @Nested
  @DisplayName("영화(SD-32·SD-33)")
  class Movie {

    @Test
    @DisplayName("케이스 168 — TV 12429가 저장돼 있으면 영화 12429 후보는 savedCowatchTitleId null, TV 행만 그 ID")
    void marksSavedByKind() {
      long tvId = fixtures.createTitle(CowatchFixtures.telefrancais());
      given(tmdbTvClient.searchByName(eq(TitleKind.TV), eq("포뇨"), any()))
          .willReturn(
              List.of(
                  new SearchItem(
                      PONYO_TMDB, TitleKind.TV, "Téléfrançais!", "Téléfrançais!", null, 3.1)));
      given(tmdbTvClient.searchByName(eq(TitleKind.MOVIE), eq("포뇨"), any()))
          .willReturn(
              List.of(
                  new SearchItem(
                      PONYO_TMDB, TitleKind.MOVIE, "벼랑 위의 포뇨", "崖の上のポニョ", "2008-07-19", 9.8)));
      given(wikidataClient.netflixIdsByTmdb(any(), any()))
          .willReturn(new NetflixPairs(Map.of(), NetflixPairs.OK));

      List<TmdbCandidatesResult.Item> items =
          collectService.tmdbCandidates(new TmdbCandidateQuery("포뇨")).items();

      assertThat(items)
          .extracting(
              TmdbCandidatesResult.Item::kind, TmdbCandidatesResult.Item::savedCowatchTitleId)
          .containsExactly(tuple("MOVIE", null), tuple("TV", tvId));
    }

    @Test
    @DisplayName(
        "케이스 169 — 영화 미리보기: 1행(통산 1·시즌 1·1화), 영화 제목 한·영, release_date, 100분 → 6,120초, 특별편 0, DB 쓰기 없음")
    void previewsMovie() {
      fixtures.stubMovie(ponyoMovie(100));

      TmdbPreviewResult preview =
          collectService.tmdbPreview(new TmdbPreviewQuery(String.valueOf(PONYO_TMDB), "MOVIE"));

      assertThat(preview.episodes())
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row.cumulativeNumber()).isEqualTo(1);
                assertThat(row.seasonNumber()).isEqualTo(1);
                assertThat(row.episodeNumber()).isEqualTo(1);
                assertThat(row.titleKo()).isEqualTo("벼랑 위의 포뇨");
                assertThat(row.titleEn()).isEqualTo("Ponyo");
                assertThat(row.airDate()).isEqualTo(PONYO_RELEASE);
                assertThat(row.tmdbRuntimeMin()).isEqualTo(100);
                assertThat(row.runtimeSec()).isEqualTo(6_120);
              });
      assertThat(preview.specialsSkipped()).isZero();
      assertThat(preview.upcomingSkipped()).isZero();
      then(tmdbTvClient).should(never()).fetchShow(anyLong(), any());
      assertThat(count("SELECT count(*) FROM cowatch_title")).isZero();
      assertThat(count("SELECT count(*) FROM cowatch_episode")).isZero();
    }

    @Test
    @DisplayName("케이스 170 — 개봉 전 영화는 0행·upcomingSkipped 1, runtime 0이면 1행·러닝타임 null·INCOMPLETE")
    void handlesUnreleasedMovie() {
      fixtures.stubMovie(
          withEpisodes(
              ponyoMovie(100),
              List.of(new ShowEpisode(1, 1, "벼랑 위의 포뇨", "Ponyo", TODAY.plusDays(1), 100))));

      TmdbPreviewResult upcoming =
          collectService.tmdbPreview(new TmdbPreviewQuery(String.valueOf(PONYO_TMDB), "MOVIE"));

      assertThat(upcoming.episodes()).isEmpty();
      assertThat(upcoming.upcomingSkipped()).isEqualTo(1);

      CowatchTitleResult created = createMovie(ponyoMovie(0));
      assertThat(created.episodes())
          .singleElement()
          .satisfies(row -> assertThat(row.runtimeSec()).isNull());
      assertThat(created.status()).isEqualTo("INCOMPLETE");
    }

    @Test
    @DisplayName("케이스 171 — 영화 추가: 1행, result.kind MOVIE, 작품명은 영화 title 한·영, 이력 create의 kind MOVIE")
    void createsMovie() {
      CowatchTitleResult result = createMovie(ponyoMovie(100));

      assertThat(result.kind()).isEqualTo("MOVIE");
      assertThat(result.titleKo()).isEqualTo("벼랑 위의 포뇨");
      assertThat(result.titleEn()).isEqualTo("Ponyo");
      assertThat(result.episodes())
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row.seasonNumber()).isEqualTo(1);
                assertThat(row.episodeNumber()).isEqualTo(1);
                assertThat(row.runtimeSec()).isEqualTo(6_120);
                assertThat(row.runtimeSource()).isEqualTo("TMDB");
              });
      assertThat(fixtures.titleRow(result.cowatchTitleId()).get("kind")).isEqualTo("MOVIE");
      assertThat(titleService.detail(result.cowatchTitleId()).kind()).isEqualTo("MOVIE");
      assertThat(lastAuditDetail())
          .contains("\"kind\": \"MOVIE\"")
          .contains("\"tmdbId\": 12429")
          .contains("\"episodeCount\": 1")
          .contains("\"specialsSkipped\": 0");
    }

    @Test
    @DisplayName(
        "케이스 172 — TV 12429 저장 뒤 영화 12429 추가는 200 / 영화 12429 두 번은 409 + 그 cowatchTitleId, TMDB 호출 없음")
    void keepsUniquenessPerKind() {
      long tvId = fixtures.createTitle(CowatchFixtures.telefrancais());

      long movieId = createMovie(ponyoMovie(100)).cowatchTitleId();

      assertThat(movieId).isNotEqualTo(tvId);
      assertThatThrownBy(() -> createMovie(ponyoMovie(100)))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception -> {
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COWATCH_TITLE_EXISTS);
                assertThat(exception.getProperties()).containsEntry("cowatchTitleId", movieId);
              });
      then(tmdbTvClient).should(times(1)).fetchMovie(eq(PONYO_TMDB), any());
      assertThat(count("SELECT count(*) FROM cowatch_title WHERE deleted_at IS NULL")).isEqualTo(2);
    }

    @Test
    @DisplayName(
        "케이스 174 — 영화 다시 받기: movie 뼈대로 부르고 회차 하나 그대로·러닝타임 6,180초(수동 값이면 유지) / TMDB 404는 502·lastError")
    void refreshesMovie() {
      long titleId = fixtures.createMovie(ponyoMovie(100));
      long episodeId = fixtures.episodeId(titleId, 1);
      fixtures.stubMovie(ponyoMovie(101));

      CowatchTitleResult refreshed = refresh(titleId).result();

      assertThat(refreshed.episodes())
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row.cowatchEpisodeId()).isEqualTo(episodeId);
                assertThat(row.runtimeSec()).isEqualTo(6_180);
              });
      then(tmdbTvClient).should(never()).fetchShow(anyLong(), any());

      titleService.updateRuntime(
          new UpdateRuntimeCommand(titleId, episodeId, IntNode.valueOf(6_000), ACTOR));
      fixtures.stubMovie(ponyoMovie(102));
      assertThat(refresh(titleId).result().episodes().getFirst().runtimeSec()).isEqualTo(6_000);

      given(tmdbTvClient.fetchMovie(anyLong(), any()))
          .willThrow(CowatchException.tmdbTitleNotFound("movie", PONYO_TMDB));
      assertFails(() -> refresh(titleId), ErrorCode.TMDB_UNAVAILABLE);
      CowatchTitleResult failed = titleService.detail(titleId);
      assertThat(failed.lastError().code()).isEqualTo("tmdb-unavailable");
      assertThat(failed.lastError().message()).contains("movie/12429").contains("404");
    }
  }

  @Nested
  @DisplayName("TMDB 배경 목록(#27, SD-34)")
  class Backdrops {

    @Test
    @DisplayName(
        "케이스 179 — 209867: 배경 4장(null 3·ja 1), 대표 배경이 null 그림 중 셋째 → 3장, 셋째가 첫 자리, 주소 규칙, 쓰기·이력 없음")
    void listsNeutralBackdrops() {
      long titleId = fixtures.createTitle(frierenShow(3));
      long auditBefore = auditCount();
      Map<String, Object> before = fixtures.titleRow(titleId);
      given(tmdbTvClient.fetchBackdrops(eq(TmdbTitleKey.tv(FRIEREN_TMDB)), any()))
          .willReturn(
              new TmdbTvClient.Backdrops(
                  "/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg",
                  List.of(
                      new TmdbTvClient.BackdropImage("/a.jpg", 3840, 2160, null),
                      new TmdbTvClient.BackdropImage("/j.jpg", 1920, 1080, "ja"),
                      new TmdbTvClient.BackdropImage("/b.jpg", 1920, 1080, null),
                      new TmdbTvClient.BackdropImage(
                          "/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg", 3840, 2160, null))));

      List<TmdbBackdropsResult.Backdrop> backdrops =
          collectService.tmdbBackdrops(titleId).backdrops();

      assertThat(backdrops)
          .extracting(TmdbBackdropsResult.Backdrop::filePath)
          .containsExactly("/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg", "/a.jpg", "/b.jpg");
      assertThat(backdrops.getFirst().imageUrl())
          .isEqualTo("https://image.tmdb.org/t/p/original/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg");
      assertThat(backdrops.getFirst().thumbnailUrl())
          .isEqualTo("https://image.tmdb.org/t/p/w300/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg");
      assertThat(auditCount()).isEqualTo(auditBefore);
      assertThat(fixtures.titleRow(titleId)).isEqualTo(before);
    }

    @Test
    @DisplayName("케이스 180 — 영화 작품은 movie 키로 부른다")
    void listsMovieBackdrops() {
      long titleId = fixtures.createMovie(ponyoMovie(100));
      given(tmdbTvClient.fetchBackdrops(any(), any()))
          .willReturn(
              new TmdbTvClient.Backdrops(
                  "/1QmEcK0w2Ub4Hm094fHbZT8vA7o.jpg",
                  List.of(
                      new TmdbTvClient.BackdropImage(
                          "/1QmEcK0w2Ub4Hm094fHbZT8vA7o.jpg", 1920, 1080, null))));

      assertThat(collectService.tmdbBackdrops(titleId).backdrops())
          .extracting(TmdbBackdropsResult.Backdrop::filePath)
          .containsExactly("/1QmEcK0w2Ub4Hm094fHbZT8vA7o.jpg");
      then(tmdbTvClient).should().fetchBackdrops(eq(TmdbTitleKey.movie(PONYO_TMDB)), any());
    }

    @Test
    @DisplayName(
        "케이스 182 — TMDB 5xx·404는 502, 마감 45초를 넘기면 504, 지운 작품은 404. 어느 경우도 last_* 그대로, 이력 없음")
    void keepsLastFieldsOnFailure() {
      long titleId = fixtures.createTitle(frierenShow(3));
      long auditBefore = auditCount();
      Map<String, Object> before = fixtures.titleRow(titleId);

      given(tmdbTvClient.fetchBackdrops(any(), any()))
          .willThrow(CowatchException.tmdbUnavailable("TMDB tv/209867 returned 503"));
      assertFails(() -> collectService.tmdbBackdrops(titleId), ErrorCode.TMDB_UNAVAILABLE);

      willAnswer(
              invocation -> {
                throw CowatchException.tmdbUnavailable(
                    "TMDB tv/209867 returned 404 — the title is gone from TMDB");
              })
          .given(tmdbTvClient)
          .fetchBackdrops(any(), any());
      assertFails(() -> collectService.tmdbBackdrops(titleId), ErrorCode.TMDB_UNAVAILABLE);

      willAnswer(
              invocation -> {
                testClock().advance(Duration.ofSeconds(46));
                return new TmdbTvClient.Backdrops(null, List.of());
              })
          .given(tmdbTvClient)
          .fetchBackdrops(any(), any());
      assertFails(() -> collectService.tmdbBackdrops(titleId), ErrorCode.COLLECT_TIMEOUT);

      assertThat(fixtures.titleRow(titleId)).isEqualTo(before);
      assertThat(auditCount()).isEqualTo(auditBefore);

      titleService.delete(new DeleteCowatchTitleCommand(titleId, ACTOR));
      assertFails(() -> collectService.tmdbBackdrops(titleId), ErrorCode.COWATCH_TITLE_NOT_FOUND);
    }
  }

  private CowatchTitleResult createMovie(Show movie) {
    fixtures.stubMovie(movie);
    return collectService.create(
        new CreateCowatchTitleCommand(
            JsonNodeFactory.instance.numberNode(movie.tmdbId()),
            JsonNodeFactory.instance.stringNode("MOVIE"),
            ACTOR));
  }

  private CowatchTitleResult create(long tmdbId) {
    return collectService.create(
        new CreateCowatchTitleCommand(JsonNodeFactory.instance.numberNode(tmdbId), null, ACTOR));
  }

  private TmdbRefreshResult refresh(long titleId) {
    return collectService.tmdbRefresh(new RefreshTmdbCommand(titleId, ACTOR));
  }

  private long count(String sql) {
    return cowatchDb.sql(sql).query(Long.class).single();
  }

  private String lastAuditDetail() {
    return adminDb
        .sql("SELECT detail::text FROM admin_audit_log ORDER BY id DESC LIMIT 1")
        .query(String.class)
        .single();
  }

  static void assertFails(ThrowingCallable callable, ErrorCode code) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
  }
}
