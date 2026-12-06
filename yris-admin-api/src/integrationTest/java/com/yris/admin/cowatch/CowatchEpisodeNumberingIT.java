package com.yris.admin.cowatch;

import static com.yris.admin.cowatch.CowatchFixtures.APOTHECARY_TMDB;
import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_NETFLIX;
import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_TMDB;
import static com.yris.admin.cowatch.CowatchFixtures.SEASONS;
import static com.yris.admin.cowatch.CowatchFixtures.apothecaryShow;
import static com.yris.admin.cowatch.CowatchFixtures.frierenGroup;
import static com.yris.admin.cowatch.CowatchFixtures.frierenGroups;
import static com.yris.admin.cowatch.CowatchFixtures.frierenShow;
import static com.yris.admin.cowatch.CowatchFixtures.group;
import static com.yris.admin.cowatch.CowatchFixtures.netflix;
import static com.yris.admin.cowatch.CowatchFixtures.videos;
import static com.yris.admin.cowatch.CowatchTmdbCollectIT.assertFails;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.never;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.dto.interdomain.command.AddEpisodeCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangeEpisodeNumberCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteEpisodeCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTmdbCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SelectEpisodeGroupCommand;
import com.yris.admin.cowatch.dto.interdomain.command.UpdateRuntimeCommand;
import com.yris.admin.cowatch.dto.interdomain.query.CowatchHistoryQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchHistoryPageResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.EpisodeAddResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbEpisodeGroupsResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbRefreshResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.CowatchAuditActions;
import com.yris.admin.cowatch.service.TmdbTvClient.EpisodeGroup;
import com.yris.admin.cowatch.service.TmdbTvClient.EpisodeGroupSummary;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupEpisode;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupPart;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.IntNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.NullNode;

/**
 * 같이보기 시즌·화 번호 — TMDB 에피소드 그룹 후보·정하기·다시 받기, 번호 고치기·되돌리기, 회차 직접 추가·지우기(SPEC §4 케이스 152·195~216, ARCH
 * LD-16~LD-19, SD-35~SD-38).
 *
 * <p>TMDB 클라이언트는 가짜다 — 그룹 응답은 프리렌 TMDB 실데이터를 줄인 픽스처({@link CowatchFixtures#frierenGroup})나 손으로 만든
 * 그룹을 심는다. 번호 칸·제약은 형제 cowatch-api {@code V11}이 만든 실제 표에서 돈다.
 */
class CowatchEpisodeNumberingIT extends CowatchIntegrationTest {

  private static final String OTHER_GROUP = "bbbbbbbbbbbbbbbbbbbbbbbb";

  @Nested
  @DisplayName("그룹 후보·정하기")
  class Groups {

    @Test
    @DisplayName(
        "케이스 195 — 그룹 후보: TMDB 순서 5줄, 「Seasons」 쓸 수 있음·시즌 [1x28, 2x10]·ungroupedCount 0, 쓰기·이력·last_* 없음")
    void listsCandidates() {
      long titleId = fixtures.defaultFrieren();
      stubFrierenGroups();
      Map<String, Object> titleBefore = fixtures.titleRow(titleId);
      long auditBefore = auditCount();

      TmdbEpisodeGroupsResult result = collectService.tmdbEpisodeGroups(titleId);

      assertThat(result.selectedGroupId()).isNull();
      assertThat(result.groups())
          .extracting(TmdbEpisodeGroupsResult.Group::groupId)
          .containsExactlyElementsOf(
              frierenGroups().stream().map(EpisodeGroupSummary::groupId).toList());
      TmdbEpisodeGroupsResult.Group seasons =
          result.groups().stream()
              .filter(g -> g.groupId().equals(SEASONS))
              .findFirst()
              .orElseThrow();
      assertThat(seasons.name()).isEqualTo("Seasons");
      assertThat(seasons.type()).isEqualTo(6);
      assertThat(seasons.usable()).isTrue();
      assertThat(seasons.unusableReason()).isNull();
      assertThat(seasons.seasons())
          .containsExactly(
              new TmdbEpisodeGroupsResult.Season(1, 28), new TmdbEpisodeGroupsResult.Season(2, 10));
      assertThat(seasons.ungroupedCount()).isZero();
      assertThat(result.groups()).allSatisfy(group -> assertThat(group.usable()).isTrue());
      assertThat(fixtures.titleRow(titleId)).isEqualTo(titleBefore);
      assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    @DisplayName(
        "케이스 196 — 그룹 정하기: 1x29~1x38이 2x1~2x10, 회차 ID·링크·사라짐·연결·수동 러닝타임 그대로, 이력 episode_group_update")
    void selectsGroup() {
      long titleId = fixtures.defaultFrieren();
      long thirtieth = fixtures.episodeId(titleId, 30);
      titleService.updateRuntime(
          new UpdateRuntimeCommand(titleId, thirtieth, IntNode.valueOf(1_700), ACTOR));
      CowatchFixtures.OurAnime anime = fixtures.insertAnime(38);
      titleService.saveEpisodeLinks(
          new SaveEpisodeLinksCommand(
              titleId,
              anime.animeId(),
              List.of(
                  new SaveEpisodeLinksCommand.Link(
                      fixtures.episodeId(titleId, 29), anime.episode(29))),
              ACTOR));
      Map<Long, Map<String, Object>> before = rowsById(titleId);
      fixtures.stubShow(frierenShow(38));
      fixtures.stubGroup(frierenGroup(SEASONS));

      TmdbRefreshResult result = select(titleId, SEASONS);

      CowatchTitleResult title = result.result();
      assertThat(title.tmdbEpisodeGroup())
          .isEqualTo(new CowatchTitleResult.EpisodeGroup(SEASONS, "Seasons"));
      assertThat(title.lastError()).isNull();
      assertThat(title.episodes()).hasSize(38);
      for (CowatchTitleResult.Episode episode : title.episodes()) {
        int tmdbEpisode = episode.tmdbEpisodeNumber();
        int season = tmdbEpisode <= 28 ? 1 : 2;
        int number = tmdbEpisode <= 28 ? tmdbEpisode : tmdbEpisode - 28;
        assertThat(List.of(episode.seasonNumber(), episode.episodeNumber()))
            .as("TMDB 1x%d", tmdbEpisode)
            .containsExactly(season, number);
        assertThat(List.of(episode.autoSeasonNumber(), episode.autoEpisodeNumber()))
            .containsExactly(season, number);
        assertThat(episode.numberSource()).isEqualTo("TMDB");
        assertThat(episode.cumulativeNumber()).isEqualTo(tmdbEpisode);
      }
      Map<Long, Map<String, Object>> after = rowsById(titleId);
      assertThat(after.keySet()).isEqualTo(before.keySet());
      for (Long id : before.keySet()) {
        for (String column :
            List.of(
                "netflix_video_id", "gone_video_id", "link_source", "episode_id", "runtime_sec")) {
          assertThat(after.get(id).get(column))
              .as("%d %s", id, column)
              .isEqualTo(before.get(id).get(column));
        }
      }
      assertThat(after.get(thirtieth).get("runtime_source")).isEqualTo("MANUAL");
      assertThat(lastAudit())
          .containsEntry("action", CowatchAuditActions.EPISODE_GROUP_UPDATE)
          .hasEntrySatisfying(
              "detail",
              detail ->
                  assertThat(detail.toString())
                      .contains("\"renumbered\": 10")
                      .contains("\"groupName\": \"Seasons\""));
    }

    @Test
    @DisplayName("케이스 197 — 같은 응답으로 그룹 정하기를 한 번 더, 다시 받기를 두 번 해도 행 ID·번호·통산이 그대로이고 새 행이 없다")
    void staysStable() {
      long titleId = fixtures.linkedFrieren();
      fixtures.stubGroup(frierenGroup(SEASONS));
      select(titleId, SEASONS);
      Map<Long, String> numbers = numbersById(titleId);

      select(titleId, SEASONS);
      refresh(titleId);
      refresh(titleId);

      assertThat(numbersById(titleId)).isEqualTo(numbers);
      assertThat(liveCount(titleId)).isEqualTo(38);
    }

    @Test
    @DisplayName("케이스 198 — 풀기: 그룹 null, 같이보기 번호가 TMDB 번호로, 직접 고친 1x30(3x1)은 그대로")
    void unsetsGroup() {
      long titleId = fixtures.createTitle(frierenShow(38));
      fixtures.stubGroup(frierenGroup(SEASONS));
      select(titleId, SEASONS);
      long thirtieth = episodeIdByTmdb(titleId, 30);
      number(titleId, thirtieth, 3, 1);

      CowatchTitleResult title = select(titleId, null).result();

      assertThat(title.tmdbEpisodeGroup()).isNull();
      assertThat(fixtures.titleRow(titleId).get("tmdb_episode_group_name")).isNull();
      for (CowatchTitleResult.Episode episode : title.episodes()) {
        if (episode.cowatchEpisodeId() == thirtieth) {
          assertThat(List.of(episode.seasonNumber(), episode.episodeNumber()))
              .containsExactly(3, 1);
          assertThat(episode.numberSource()).isEqualTo("MANUAL");
        } else {
          assertThat(List.of(episode.seasonNumber(), episode.episodeNumber()))
              .containsExactly(1, episode.tmdbEpisodeNumber());
        }
      }
    }

    @Test
    @DisplayName("케이스 199 — 「Cours」를 고른 약사의 혼잣말에 49화가 방영되면 4x13으로 더해지고, TMDB가 그룹 이름을 바꾸면 이름이 갱신된다")
    void refreshKeepsUsingGroup() {
      long titleId = fixtures.createTitle(apothecaryShow(48));
      String cours = "cccccccccccccccccccccccc";
      fixtures.stubGroup(group(cours, "Cours", APOTHECARY_TMDB, 12, 12, 12, 12));
      select(titleId, cours);
      fixtures.stubShow(apothecaryShow(49));

      TmdbRefreshResult refreshed = refresh(titleId);

      assertThat(refreshed.summary().added()).containsExactly(49);
      CowatchTitleResult.Episode added = byTmdb(refreshed.result(), 49);
      assertThat(List.of(added.seasonNumber(), added.episodeNumber())).containsExactly(4, 13);

      fixtures.stubGroup(group(cours, "Cours (BD)", APOTHECARY_TMDB, 12, 12, 12, 12));
      CowatchTitleResult renamed = refresh(titleId).result();

      assertThat(renamed.tmdbEpisodeGroup().name()).isEqualTo("Cours (BD)");
      assertThat(lastAudit().get("detail").toString())
          .contains("\"tmdbEpisodeGroupName\": {\"to\": \"Cours (BD)\", \"from\": \"Cours\"}");
    }

    @Test
    @DisplayName(
        "케이스 200 — TMDB 404 그룹·다른 작품의 그룹은 404 tmdb-episode-group-not-found, 그룹·회차·last_* 그대로, 이력 없음")
    void rejectsUnknownGroups() {
      long titleId = fixtures.createTitle(frierenShow(38));
      given(tmdbTvClient.fetchEpisodeGroup(eq(OTHER_GROUP), any())).willReturn(Optional.empty());
      String foreign = "dddddddddddddddddddddddd";
      fixtures.stubGroup(group(foreign, "Other", 1L, 38));
      Map<String, Object> titleBefore = fixtures.titleRow(titleId);
      Map<Long, String> numbers = numbersById(titleId);
      long auditBefore = auditCount();

      assertFails(() -> select(titleId, OTHER_GROUP), ErrorCode.TMDB_EPISODE_GROUP_NOT_FOUND);
      assertFails(() -> select(titleId, foreign), ErrorCode.TMDB_EPISODE_GROUP_NOT_FOUND);

      assertThat(fixtures.titleRow(titleId)).isEqualTo(titleBefore);
      assertThat(numbersById(titleId)).isEqualTo(numbers);
      assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    @DisplayName(
        "케이스 201 — 특별편·본편이 섞인 그룹은 422 tmdb-episode-group-unusable·reason MIXED_SPECIALS, 무변경·이력 없음")
    void rejectsUnusableGroup() {
      long titleId = fixtures.createTitle(frierenShow(38));
      String mixed = "eeeeeeeeeeeeeeeeeeeeeeee";
      fixtures.stubGroup(
          new EpisodeGroup(
              mixed,
              "Mixed",
              6,
              List.of(
                  new GroupPart(
                      1,
                      List.of(
                          new GroupEpisode(0, 1, 0, FRIEREN_TMDB),
                          new GroupEpisode(1, 1, 1, FRIEREN_TMDB))))));
      Map<String, Object> titleBefore = fixtures.titleRow(titleId);
      long auditBefore = auditCount();

      assertThatThrownBy(() -> select(titleId, mixed))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception -> {
                assertThat(exception.getErrorCode())
                    .isEqualTo(ErrorCode.TMDB_EPISODE_GROUP_UNUSABLE);
                assertThat(exception.getProperties()).containsEntry("reason", "MIXED_SPECIALS");
              });
      assertThat(fixtures.titleRow(titleId)).isEqualTo(titleBefore);
      assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    @DisplayName(
        "케이스 202 — 다시 받기: 저장된 그룹이 TMDB 404면 502, 못 쓰게 바뀌면 422 reason. 둘 다 lastError·실패 줄, 회차·그룹 그대로")
    void recordsStoredGroupFailures() {
      long titleId = fixtures.createTitle(frierenShow(38));
      fixtures.stubGroup(frierenGroup(SEASONS));
      select(titleId, SEASONS);
      Map<Long, String> numbers = numbersById(titleId);

      given(tmdbTvClient.fetchEpisodeGroup(eq(SEASONS), any())).willReturn(Optional.empty());
      assertFails(() -> refresh(titleId), ErrorCode.TMDB_UNAVAILABLE);
      CowatchTitleResult gone = titleService.detail(titleId);
      assertThat(gone.lastError().code()).isEqualTo("tmdb-unavailable");
      assertThat(gone.tmdbEpisodeGroup().groupId()).isEqualTo(SEASONS);
      assertThat(lastAudit().get("detail").toString()).contains("\"outcome\": \"FAILED\"");

      fixtures.stubGroup(
          new EpisodeGroup(
              SEASONS,
              "Seasons",
              6,
              List.of(
                  new GroupPart(1, List.of(new GroupEpisode(1, 1, 0, FRIEREN_TMDB))),
                  new GroupPart(2, List.of(new GroupEpisode(1, 1, 0, FRIEREN_TMDB))))));
      assertFails(() -> refresh(titleId), ErrorCode.TMDB_EPISODE_GROUP_UNUSABLE);
      CowatchTitleResult unusable = titleService.detail(titleId);
      assertThat(unusable.lastError().stage()).isEqualTo("TMDB");
      assertThat(unusable.lastError().code()).isEqualTo("tmdb-episode-group-unusable");
      assertThat(unusable.status()).isEqualTo("FAILED");
      assertThat(lastAudit().get("detail").toString())
          .contains("\"code\": \"tmdb-episode-group-unusable\"")
          .contains("\"reason\": \"DUPLICATE_EPISODE\"");
      assertThat(numbersById(titleId)).isEqualTo(numbers);
    }
  }

  @Nested
  @DisplayName("번호 겹침(SD-38)")
  class Conflicts {

    @Test
    @DisplayName("케이스 203 — US-9.5: 1x30을 2x1로 고친 뒤 「Seasons」면 409 conflicts, 회차·그룹·last_*·이력 그대로")
    void blocksGroupSelection() {
      long titleId = fixtures.createTitle(frierenShow(38));
      long twentyNinth = episodeIdByTmdb(titleId, 29);
      long thirtieth = episodeIdByTmdb(titleId, 30);
      number(titleId, thirtieth, 2, 1);
      fixtures.stubGroup(frierenGroup(SEASONS));
      Map<String, Object> titleBefore = fixtures.titleRow(titleId);
      Map<Long, String> numbers = numbersById(titleId);
      long auditBefore = auditCount();

      assertThatThrownBy(() -> select(titleId, SEASONS))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception -> {
                assertThat(exception.getErrorCode())
                    .isEqualTo(ErrorCode.COWATCH_EPISODE_NUMBER_CONFLICT);
                assertThat(exception.getProperties().get("conflicts"))
                    .isEqualTo(
                        List.of(
                            conflict(2, 1, entry(thirtieth, 1, 30), entry(twentyNinth, 1, 29))));
              });
      assertThat(fixtures.titleRow(titleId)).isEqualTo(titleBefore);
      assertThat(numbersById(titleId)).isEqualTo(numbers);
      assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    @DisplayName(
        "케이스 204 — US-10.3: 직접 추가 2x11이 있는데 TMDB 1x39가 방영되면 다시 받기 409, 1x39 행 없음, last_*·상태·이력 그대로")
    void blocksRefresh() {
      long titleId = fixtures.createTitle(frierenShow(38));
      fixtures.stubGroup(frierenGroup(SEASONS));
      select(titleId, SEASONS);
      long added = add(titleId, 2, 11).cowatchEpisodeId();
      fixtures.stubShow(frierenShow(39));
      Map<String, Object> titleBefore = fixtures.titleRow(titleId);
      long auditBefore = auditCount();

      assertThatThrownBy(() -> refresh(titleId))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception ->
                  assertThat(exception.getProperties().get("conflicts"))
                      .isEqualTo(
                          List.of(conflict(2, 11, entry(added, null, null), entry(null, 1, 39)))));
      assertThat(liveCount(titleId)).isEqualTo(39);
      assertThat(
              fixtures.count(
                  "SELECT count(*) FROM cowatch_episode WHERE cowatch_title_id = :id"
                      + " AND tmdb_episode_number = 39",
                  Map.of("id", titleId)))
          .isZero();
      assertThat(fixtures.titleRow(titleId)).isEqualTo(titleBefore);
      assertThat(auditCount()).isEqualTo(auditBefore);
    }
  }

  @Nested
  @DisplayName("번호 고치기·되돌리기(SD-36)")
  class NumberEdits {

    @Test
    @DisplayName("케이스 205 — US-9.3: 1x25 → 2x1 직접 번호, 다시 받기·그룹 고르기·풀기 뒤에도 2x1, 되돌리면 1x25")
    void editsAndReverts() {
      long titleId = fixtures.createTitle(apothecaryShow(48));
      long target = episodeIdByTmdb(titleId, 25);

      CowatchTitleResult edited = number(titleId, target, 2, 1);

      CowatchTitleResult.Episode row = byId(edited, target);
      assertThat(List.of(row.seasonNumber(), row.episodeNumber())).containsExactly(2, 1);
      assertThat(row.numberSource()).isEqualTo("MANUAL");
      assertThat(row.cumulativeNumber()).as("1시즌 47화 뒤").isEqualTo(48);
      assertThat(byTmdb(edited, 26).cumulativeNumber()).isEqualTo(25);
      assertThat(lastAudit())
          .containsEntry("action", CowatchAuditActions.EPISODE_NUMBER_UPDATE)
          .hasEntrySatisfying(
              "detail",
              detail ->
                  assertThat(detail.toString())
                      .contains(
                          "\"from\": {\"numberSource\": \"TMDB\", \"seasonNumber\": 1, \"episodeNumber\": 25}")
                      .contains(
                          "\"to\": {\"numberSource\": \"MANUAL\", \"seasonNumber\": 2, \"episodeNumber\": 1}"));

      refresh(titleId);
      String seasons = "ffffffffffffffffffffffff";
      fixtures.stubGroup(group(seasons, "Seasons", APOTHECARY_TMDB, 24, 24));
      select(titleId, seasons);
      CowatchTitleResult unset = select(titleId, null).result();
      assertThat(List.of(byId(unset, target).seasonNumber(), byId(unset, target).episodeNumber()))
          .containsExactly(2, 1);
      assertThat(byId(unset, target).numberSource()).isEqualTo("MANUAL");

      CowatchTitleResult reverted = revert(titleId, target);
      assertThat(
              List.of(
                  byId(reverted, target).seasonNumber(), byId(reverted, target).episodeNumber()))
          .containsExactly(1, 25);
      assertThat(byId(reverted, target).numberSource()).isEqualTo("TMDB");
    }

    @Test
    @DisplayName("케이스 206 — US-9.4: 다른 회차가 쓰는 번호로 고치거나, 되돌릴 자동 번호를 다른 회차가 쓰면 409, 무변경·이력 없음")
    void rejectsTakenNumbers() {
      long titleId = fixtures.createTitle(apothecaryShow(48));
      long first = episodeIdByTmdb(titleId, 25);
      long second = episodeIdByTmdb(titleId, 26);
      long third = episodeIdByTmdb(titleId, 27);
      number(titleId, first, 2, 1);
      long auditBefore = auditCount();

      assertThatThrownBy(() -> number(titleId, second, 2, 1))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception ->
                  assertThat(exception.getProperties().get("conflicts"))
                      .isEqualTo(
                          List.of(conflict(2, 1, entry(first, 1, 25), entry(second, 1, 26)))));

      number(titleId, third, 1, 25);
      auditBefore = auditCount();
      Map<Long, String> numbers = numbersById(titleId);
      assertThatThrownBy(() -> revert(titleId, first))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception ->
                  assertThat(exception.getProperties().get("conflicts"))
                      .isEqualTo(
                          List.of(conflict(1, 25, entry(third, 1, 27), entry(first, 1, 25)))));
      assertThat(numbersById(titleId)).isEqualTo(numbers);
      assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    @DisplayName("케이스 207 — MANUAL 2x1에 2x1은 무변경, TMDB 1x3에 1x3은 MANUAL로 바뀜, TMDB 행 되돌리기는 무변경")
    void treatsSameNumbers() {
      long titleId = fixtures.createTitle(apothecaryShow(48));
      long manual = episodeIdByTmdb(titleId, 25);
      number(titleId, manual, 2, 1);
      long auditBefore = auditCount();

      number(titleId, manual, 2, 1);
      assertThat(auditCount()).isEqualTo(auditBefore);

      long third = episodeIdByTmdb(titleId, 3);
      CowatchTitleResult same = number(titleId, third, 1, 3);
      assertThat(byId(same, third).numberSource()).isEqualTo("MANUAL");
      assertThat(auditCount()).isEqualTo(auditBefore + 1);

      revert(titleId, episodeIdByTmdb(titleId, 4));
      assertThat(auditCount()).isEqualTo(auditBefore + 1);
    }
  }

  @Nested
  @DisplayName("회차 직접 추가·지우기(SD-37)")
  class ManualEpisodes {

    @Test
    @DisplayName(
        "케이스 209 — US-10.1: 「Seasons」 프리렌에 2x11·1,500초, 직접 추가 표시·출처 MANUAL·통산 39·누락, 이력 episode_add")
    void addsEpisode() {
      long titleId = fixtures.linkedFrieren();
      fixtures.stubGroup(frierenGroup(SEASONS));
      select(titleId, SEASONS);

      EpisodeAddResult added = add(titleId, 2, 11);

      CowatchTitleResult.Episode row = byId(added.result(), added.cowatchEpisodeId());
      assertThat(row.manuallyAdded()).isTrue();
      assertThat(row.numberSource()).isEqualTo("MANUAL");
      assertThat(row.runtimeSource()).isEqualTo("MANUAL");
      assertThat(row.runtimeSec()).isEqualTo(1_500);
      assertThat(row.autoSeasonNumber()).isNull();
      assertThat(row.autoEpisodeNumber()).isNull();
      assertThat(row.tmdbSeasonNumber()).isNull();
      assertThat(row.tmdbEpisodeNumber()).isNull();
      assertThat(row.tmdbRuntimeMin()).isNull();
      assertThat(row.tmdbMissing()).isFalse();
      assertThat(row.cumulativeNumber()).isEqualTo(39);
      assertThat(added.result().status()).isEqualTo("INCOMPLETE");
      assertThat(lastAudit())
          .containsEntry("action", CowatchAuditActions.EPISODE_ADD)
          .hasEntrySatisfying(
              "detail",
              detail ->
                  assertThat(detail.toString())
                      .contains("\"seasonNumber\": 2")
                      .contains("\"episodeNumber\": 11")
                      .contains("\"cumulativeNumber\": 39"));
    }

    @Test
    @DisplayName("케이스 210 — US-10.2: 1~28화 작품에 1x5는 409(새 회차 칸은 null), 1x29는 200이고 다른 회차 번호·ID 그대로")
    void rejectsTakenNumberOnAdd() {
      long titleId = fixtures.createTitle(frierenShow(28));
      long fifth = episodeIdByTmdb(titleId, 5);
      Map<Long, String> numbers = numbersById(titleId);

      assertThatThrownBy(() -> add(titleId, 1, 5))
          .isInstanceOfSatisfying(
              CowatchException.class,
              exception ->
                  assertThat(exception.getProperties().get("conflicts"))
                      .isEqualTo(
                          List.of(conflict(1, 5, entry(fifth, 1, 5), entry(null, null, null)))));
      assertThat(liveCount(titleId)).isEqualTo(28);

      EpisodeAddResult added = add(titleId, 1, 29);

      Map<Long, String> after = numbersById(titleId);
      after.remove(added.cowatchEpisodeId());
      assertThat(after).isEqualTo(numbers);
    }

    @Test
    @DisplayName(
        "케이스 212 — 직접 추가 회차: 빈 칸이면 끼우기가 통산 순서로 채우고, 다시 받기가 빠짐 표시를 안 붙이며, #7 null은 400·값은 MANUAL")
    void treatsManualEpisodesAsRegularCells() {
      long titleId = fixtures.createTitle(frierenShow(3));
      long added = add(titleId, 1, 4).cowatchEpisodeId();

      fixtures.attach(titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 4)), "WIKIDATA");
      assertThat(fixtures.linkOf(titleId, 4)).isEqualTo(CowatchFixtures.video(4));

      TmdbRefreshResult refreshed = refresh(titleId);
      assertThat(refreshed.summary().tmdbMissing()).isEmpty();
      assertThat(byId(refreshed.result(), added).tmdbMissing()).isFalse();

      assertFails(
          () ->
              titleService.updateRuntime(
                  new UpdateRuntimeCommand(titleId, added, NullNode.getInstance(), ACTOR)),
          ErrorCode.INVALID_REQUEST);
      CowatchTitleResult changed =
          titleService.updateRuntime(
              new UpdateRuntimeCommand(titleId, added, IntNode.valueOf(1_600), ACTOR));
      assertThat(byId(changed, added).runtimeSec()).isEqualTo(1_600);
      assertThat(byId(changed, added).runtimeSource()).isEqualTo("MANUAL");
    }

    @Test
    @DisplayName(
        "케이스 213 — US-10.4: 직접 추가 2x11을 지우면 조회·개수에서 빠지고 번호를 -id로 비켜 두며 남은 통산을 다시 매김, 같은 번호로 다시 추가된다")
    void deletesAndReaddsSameNumber() {
      long titleId = fixtures.createTitle(frierenShow(38));
      long eleventh = add(titleId, 2, 11).cowatchEpisodeId();
      long twelfth = add(titleId, 2, 12).cowatchEpisodeId();

      CowatchTitleResult deleted =
          titleService.deleteEpisode(new DeleteEpisodeCommand(titleId, eleventh, ACTOR));

      assertThat(deleted.episodes())
          .extracting(CowatchTitleResult.Episode::cowatchEpisodeId)
          .doesNotContain(eleventh);
      assertThat(byId(deleted, twelfth).cumulativeNumber()).isEqualTo(39);
      Map<String, Object> raw =
          cowatchDb
              .sql("SELECT * FROM cowatch_episode WHERE id = :id")
              .param("id", eleventh)
              .query()
              .singleRow();
      assertThat(raw.get("deleted_at")).isNotNull();
      assertThat(raw.get("episode_number")).isEqualTo((int) -eleventh);
      assertThat(raw.get("cumulative_number")).isEqualTo((int) -eleventh);
      assertThat(raw.get("season_number")).isEqualTo(2);
      assertThat(lastAudit())
          .containsEntry("action", CowatchAuditActions.EPISODE_DELETE)
          .hasEntrySatisfying(
              "detail",
              detail ->
                  assertThat(detail.toString())
                      .contains("\"episodeNumber\": 11")
                      .contains("\"cumulativeNumber\": 39"));

      EpisodeAddResult again = add(titleId, 2, 11);

      assertThat(again.cowatchEpisodeId()).isNotEqualTo(eleventh);
      assertThat(byId(again.result(), twelfth).cumulativeNumber()).isEqualTo(40);
    }

    @Test
    @DisplayName("케이스 214 — TMDB 회차 지우기는 409 cowatch-episode-not-deletable, 무변경")
    void refusesToDeleteTmdbEpisodes() {
      long titleId = fixtures.createTitle(frierenShow(3));
      long first = fixtures.episodeId(titleId, 1);
      long auditBefore = auditCount();

      assertFails(
          () -> titleService.deleteEpisode(new DeleteEpisodeCommand(titleId, first, ACTOR)),
          ErrorCode.COWATCH_EPISODE_NOT_DELETABLE);

      assertThat(liveCount(titleId)).isEqualTo(3);
      assertThat(auditCount()).isEqualTo(auditBefore);
    }
  }

  @Test
  @DisplayName("케이스 215 — US-10.5: 영화 포뇨에 #28~#32는 409 cowatch-title-is-movie, TMDB 호출·쓰기·이력 없음")
  void rejectsMovies() {
    long titleId = fixtures.linkedPonyo();
    long episode = fixtures.episodeId(titleId, 1);
    long auditBefore = auditCount();
    Map<String, Object> titleBefore = fixtures.titleRow(titleId);

    assertFails(() -> collectService.tmdbEpisodeGroups(titleId), ErrorCode.COWATCH_TITLE_IS_MOVIE);
    assertFails(() -> select(titleId, SEASONS), ErrorCode.COWATCH_TITLE_IS_MOVIE);
    assertFails(() -> number(titleId, episode, 1, 2), ErrorCode.COWATCH_TITLE_IS_MOVIE);
    assertFails(() -> add(titleId, 1, 2), ErrorCode.COWATCH_TITLE_IS_MOVIE);
    assertFails(
        () -> titleService.deleteEpisode(new DeleteEpisodeCommand(titleId, episode, ACTOR)),
        ErrorCode.COWATCH_TITLE_IS_MOVIE);

    then(tmdbTvClient).should(never()).fetchEpisodeGroups(anyLong(), any());
    then(tmdbTvClient).should(never()).fetchEpisodeGroup(anyString(), any());
    assertThat(fixtures.titleRow(titleId)).isEqualTo(titleBefore);
    assertThat(auditCount()).isEqualTo(auditBefore);
  }

  @Test
  @DisplayName("케이스 152 — TMDB 호출 중에 고친 번호도 병합 뒤에 남는다(잠근 뒤 다시 읽은 출처 MANUAL을 덮지 않음)")
  void keepsNumberEditedDuringTmdbCall() {
    long titleId = fixtures.createTitle(frierenShow(38));
    long second = episodeIdByTmdb(titleId, 2);
    willAnswer(
            invocation -> {
              number(titleId, second, 3, 1);
              return frierenShow(38);
            })
        .given(tmdbTvClient)
        .fetchShow(eq(FRIEREN_TMDB), any());

    CowatchTitleResult refreshed = refresh(titleId).result();

    assertThat(
            List.of(
                byId(refreshed, second).seasonNumber(), byId(refreshed, second).episodeNumber()))
        .containsExactly(3, 1);
    assertThat(byId(refreshed, second).numberSource()).isEqualTo("MANUAL");
    assertThat(byId(refreshed, second).cumulativeNumber()).isEqualTo(38);
  }

  @Test
  @DisplayName("케이스 216 — 이력 action 거르기가 새 값 넷을 받는다")
  void filtersNewActions() {
    long titleId = fixtures.createTitle(frierenShow(38));
    fixtures.stubGroup(frierenGroup(SEASONS));
    select(titleId, SEASONS);
    number(titleId, episodeIdByTmdb(titleId, 1), 9, 1);
    long added = add(titleId, 9, 2).cowatchEpisodeId();
    titleService.deleteEpisode(new DeleteEpisodeCommand(titleId, added, ACTOR));

    for (String action :
        List.of(
            CowatchAuditActions.EPISODE_GROUP_UPDATE,
            CowatchAuditActions.EPISODE_NUMBER_UPDATE,
            CowatchAuditActions.EPISODE_ADD,
            CowatchAuditActions.EPISODE_DELETE)) {
      CowatchHistoryPageResult page =
          historyService.page(new CowatchHistoryQuery(String.valueOf(titleId), action, null, null));
      assertThat(page.items())
          .as(action)
          .singleElement()
          .extracting(CowatchHistoryPageResult.Item::action)
          .isEqualTo(action);
    }
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  private void stubFrierenGroups() {
    given(tmdbTvClient.fetchEpisodeGroups(eq(FRIEREN_TMDB), any())).willReturn(frierenGroups());
    for (EpisodeGroupSummary summary : frierenGroups()) {
      fixtures.stubGroup(frierenGroup(summary.groupId()));
    }
  }

  private TmdbRefreshResult select(long titleId, String groupId) {
    return collectService.selectEpisodeGroup(
        new SelectEpisodeGroupCommand(
            titleId,
            groupId == null ? NullNode.getInstance() : JsonNodeFactory.instance.stringNode(groupId),
            ACTOR));
  }

  private TmdbRefreshResult refresh(long titleId) {
    return collectService.tmdbRefresh(new RefreshTmdbCommand(titleId, ACTOR));
  }

  private CowatchTitleResult number(long titleId, long episodeId, int season, int episode) {
    return titleService.changeEpisodeNumber(
        new ChangeEpisodeNumberCommand(
            titleId, episodeId, IntNode.valueOf(season), IntNode.valueOf(episode), ACTOR));
  }

  private CowatchTitleResult revert(long titleId, long episodeId) {
    return titleService.changeEpisodeNumber(
        new ChangeEpisodeNumberCommand(
            titleId, episodeId, NullNode.getInstance(), NullNode.getInstance(), ACTOR));
  }

  private EpisodeAddResult add(long titleId, int season, int episode) {
    return titleService.addEpisode(
        new AddEpisodeCommand(
            titleId,
            IntNode.valueOf(season),
            IntNode.valueOf(episode),
            IntNode.valueOf(1_500),
            null,
            null,
            null,
            ACTOR));
  }

  private long episodeIdByTmdb(long titleId, int tmdbEpisode) {
    return cowatchDb
        .sql(
            """
            SELECT id FROM cowatch_episode
             WHERE cowatch_title_id = :titleId AND tmdb_season_number = 1
               AND tmdb_episode_number = :number AND deleted_at IS NULL
            """)
        .param("titleId", titleId)
        .param("number", tmdbEpisode)
        .query(Long.class)
        .single();
  }

  private long liveCount(long titleId) {
    return fixtures.count(
        "SELECT count(*) FROM cowatch_episode WHERE cowatch_title_id = :id AND deleted_at IS NULL",
        Map.of("id", titleId));
  }

  private Map<Long, Map<String, Object>> rowsById(long titleId) {
    return cowatchDb
        .sql("SELECT * FROM cowatch_episode WHERE cowatch_title_id = :id AND deleted_at IS NULL")
        .param("id", titleId)
        .query()
        .listOfRows()
        .stream()
        .collect(Collectors.toMap(row -> (Long) row.get("id"), row -> row));
  }

  /** 회차 ID → 같이보기·자동 번호·통산. 다시 받기 안정성·무변경 판정에 쓴다. */
  private Map<Long, String> numbersById(long titleId) {
    Map<Long, String> numbers = new LinkedHashMap<>();
    rowsById(titleId)
        .forEach(
            (id, row) ->
                numbers.put(
                    id,
                    "%sx%s/%sx%s#%s/%s"
                        .formatted(
                            row.get("season_number"),
                            row.get("episode_number"),
                            row.get("auto_season_number"),
                            row.get("auto_episode_number"),
                            row.get("cumulative_number"),
                            row.get("number_source"))));
    return numbers;
  }

  private Map<String, Object> lastAudit() {
    return adminDb
        .sql("SELECT action, detail::text AS detail FROM admin_audit_log ORDER BY id DESC LIMIT 1")
        .query()
        .singleRow();
  }

  private static CowatchTitleResult.Episode byId(CowatchTitleResult title, long episodeId) {
    return title.episodes().stream()
        .filter(episode -> episode.cowatchEpisodeId() == episodeId)
        .findFirst()
        .orElseThrow();
  }

  private static CowatchTitleResult.Episode byTmdb(CowatchTitleResult title, int tmdbEpisode) {
    return title.episodes().stream()
        .filter(episode -> Integer.valueOf(tmdbEpisode).equals(episode.tmdbEpisodeNumber()))
        .findFirst()
        .orElseThrow();
  }

  private static Map<String, Object> conflict(
      int season, int episode, Map<String, Object> first, Map<String, Object> second) {
    Map<String, Object> conflict = new LinkedHashMap<>();
    conflict.put("seasonNumber", season);
    conflict.put("episodeNumber", episode);
    conflict.put("episodes", List.of(first, second));
    return conflict;
  }

  private static Map<String, Object> entry(
      Long episodeId, Integer tmdbSeason, Integer tmdbEpisode) {
    Map<String, Object> entry = new LinkedHashMap<>();
    entry.put("cowatchEpisodeId", episodeId);
    entry.put("tmdbSeasonNumber", tmdbSeason);
    entry.put("tmdbEpisodeNumber", tmdbEpisode);
    return entry;
  }
}
