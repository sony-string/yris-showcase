package com.yris.admin.cowatch;

import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_NETFLIX;
import static com.yris.admin.cowatch.CowatchFixtures.collected;
import static com.yris.admin.cowatch.CowatchFixtures.frierenShow;
import static com.yris.admin.cowatch.CowatchFixtures.manualChecks;
import static com.yris.admin.cowatch.CowatchFixtures.netflix;
import static com.yris.admin.cowatch.CowatchFixtures.show;
import static com.yris.admin.cowatch.CowatchFixtures.video;
import static com.yris.admin.cowatch.CowatchFixtures.videos;
import static com.yris.admin.cowatch.CowatchTmdbCollectIT.assertFails;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.dto.interdomain.command.ClearNetflixLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachNetflixTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SetNetflixLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.UpdateRuntimeCommand;
import com.yris.admin.cowatch.dto.interdomain.query.NetflixPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCollectResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.exception.NetflixRejectReason;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.IntNode;
import tools.jackson.databind.node.LongNode;
import tools.jackson.databind.node.NullNode;

/** 회차 칸 편집 — 링크 직접 넣기·떼기, 넷플릭스 작품 떼기, 러닝타임(SPEC §4 케이스 7·8·53·80~94·83c·87d). */
class CowatchEpisodeEditIT extends CowatchIntegrationTest {

  private static final long TENSEI_NETFLIX = 81_769_856L;
  private static final long KOTARO_NETFLIX = 81_275_353L;

  @Nested
  @DisplayName("넷플릭스 작품 떼기")
  class Detach {

    @Test
    @DisplayName("케이스 80 — 그 출처 칸(자동·직접·사라짐)만 비우고 러닝타임·연결·다른 작품 링크는 그대로, 붙은 행 deleted_at")
    void clearsOnlyThatSource() {
      long titleId = fixtures.createTitle(show(237_150L, "전생 귀족", episodes(24)));
      attach(titleId, TENSEI_NETFLIX, ids(81_770_001L, 20), "MANUAL");
      attach(titleId, KOTARO_NETFLIX, ids(81_280_001L, 4), "MANUAL");
      fixtures.execute(
          "UPDATE cowatch_episode SET link_source = 'MANUAL' WHERE cumulative_number = 22",
          Map.of());
      fixtures.execute(
          "UPDATE cowatch_episode SET gone_video_id = netflix_video_id, netflix_video_id = NULL"
              + " WHERE cumulative_number = 23",
          Map.of());
      CowatchFixtures.OurAnime anime = fixtures.insertAnime(24);
      titleService.saveEpisodeLinks(
          new SaveEpisodeLinksCommand(
              titleId,
              anime.animeId(),
              List.of(
                  new SaveEpisodeLinksCommand.Link(
                      fixtures.episodeId(titleId, 21), anime.episode(21))),
              ACTOR));

      CowatchTitleResult result =
          titleService.detach(new DetachNetflixTitleCommand(titleId, KOTARO_NETFLIX, ACTOR));

      for (int number = 21; number <= 24; number++) {
        Map<String, Object> row = fixtures.episodeRow(titleId, number);
        assertThat(row.get("netflix_video_id")).isNull();
        assertThat(row.get("gone_video_id")).isNull();
        assertThat(row.get("netflix_title_ref")).isNull();
        assertThat(row.get("link_source")).isNull();
        assertThat(row.get("runtime_sec")).isEqualTo(1_560);
      }
      assertThat(fixtures.episodeRow(titleId, 21).get("episode_id")).isEqualTo(anime.episode(21));
      assertThat(fixtures.linkOf(titleId, 20)).isEqualTo(81_770_020L);
      assertThat(result.netflixTitles())
          .extracting(n -> n.netflixTitleId())
          .containsExactly(TENSEI_NETFLIX);
      assertThat(
              cowatchDb
                  .sql("SELECT deleted_at FROM cowatch_netflix_title WHERE netflix_title_id = :id")
                  .param("id", KOTARO_NETFLIX)
                  .query(java.sql.Timestamp.class)
                  .single())
          .isNotNull();
      assertThat(lastAuditDetail())
          .contains("\"cleared\": [21, 22, 23, 24]")
          .contains("\"autoCount\": 3")
          .contains("\"manualCount\": 1");
    }

    @Test
    @DisplayName("케이스 81 — 뗀 작품은 다시 수집에서 빠지고, 다시 붙이면 attachOrder = 지운 행 포함 최댓값 + 1")
    void excludesDetachedAndReattachesAfterIt() {
      long titleId = fixtures.createTitle(show(237_150L, "전생 귀족", episodes(24)));
      attach(titleId, TENSEI_NETFLIX, ids(81_770_001L, 20), "MANUAL");
      attach(titleId, KOTARO_NETFLIX, ids(81_280_001L, 4), "MANUAL");
      titleService.detach(new DetachNetflixTitleCommand(titleId, KOTARO_NETFLIX, ACTOR));

      NetflixCollectResult refreshed =
          fixtures.refresh(
              titleId,
              collected(
                  netflix(TENSEI_NETFLIX, "넷플릭스 " + TENSEI_NETFLIX, ids(81_770_001L, 20)),
                  netflix(KOTARO_NETFLIX, "넷플릭스 " + KOTARO_NETFLIX, ids(81_280_001L, 4))),
              manualChecks());
      assertThat(refreshed.summary().linked()).as("뗀 작품은 다시 수집에서 빠진다").isZero();
      assertThat(fixtures.linkOf(titleId, 21)).isNull();

      NetflixCollectResult reattached =
          attach(titleId, KOTARO_NETFLIX, ids(81_280_001L, 4), "MANUAL");

      assertThat(reattached.summary().linked()).isEqualTo(4);
      assertThat(fixtures.linkOf(titleId, 21)).isEqualTo(81_280_001L);
      assertThat(
              cowatchDb
                  .sql(
                      "SELECT attach_order FROM cowatch_netflix_title"
                          + " WHERE deleted_at IS NULL AND netflix_title_id = :id")
                  .param("id", KOTARO_NETFLIX)
                  .query(Integer.class)
                  .single())
          .isEqualTo(3);
    }

    @Test
    @DisplayName("케이스 82 — 안 붙은 작품 떼기는 404 netflix-title-not-attached")
    void rejectsUnattached() {
      long titleId = fixtures.linkedFrieren();

      assertFails(
          () -> titleService.detach(new DetachNetflixTitleCommand(titleId, 81_999_999L, ACTOR)),
          ErrorCode.NETFLIX_TITLE_NOT_ATTACHED);
    }
  }

  @Nested
  @DisplayName("링크 직접 넣기")
  class SetLink {

    @Test
    @DisplayName(
        "케이스 83 — 빈 26화에 {81700026, owner 81726714}: MANUAL, netflixTitleId 81726714, 이력 link_set")
    void setsManualLinkWithOwner() {
      long titleId = fixtures.defaultFrieren();

      CowatchTitleResult result = fixtures.setLink(titleId, 26, video(26), FRIEREN_NETFLIX);

      CowatchTitleResult.Episode episode = result.episodes().get(25);
      assertThat(episode.netflixVideoId()).isEqualTo(video(26));
      assertThat(episode.linkSource()).isEqualTo("MANUAL");
      assertThat(episode.netflixTitleId()).isEqualTo(FRIEREN_NETFLIX);
      assertThat(lastAuditAction()).isEqualTo("cowatch_title.link_set");
    }

    @Test
    @DisplayName(
        "케이스 83c — 자동·사라진 링크 ID가 아닌 ID(빈 칸·지금 직접 링크와 같은 ID)에 owner null은 400, owner 81999999는 422 OTHER_TITLE, 칸 그대로")
    void checksOwner() {
      long titleId = fixtures.defaultFrieren();
      fixtures.execute(
          "UPDATE cowatch_episode SET link_source = 'MANUAL' WHERE cumulative_number = 5",
          Map.of());
      Map<String, Object> manualRow = fixtures.episodeRow(titleId, 5);
      long before = auditCount();

      assertFails(() -> fixtures.setLink(titleId, 26, video(26), null), ErrorCode.INVALID_REQUEST);
      assertFails(() -> fixtures.setLink(titleId, 5, video(5), null), ErrorCode.INVALID_REQUEST);
      assertReason(
          () -> fixtures.setLink(titleId, 26, video(26), 81_999_999L),
          NetflixRejectReason.OTHER_TITLE);

      assertThat(fixtures.linkOf(titleId, 26)).isNull();
      assertThat(fixtures.episodeRow(titleId, 26).get("link_source")).isNull();
      assertThat(manualRow.get("netflix_video_id")).isEqualTo(video(5));
      assertThat(fixtures.episodeRow(titleId, 5)).as("지금 직접 링크 칸 그대로").isEqualTo(manualRow);
      assertThat(auditCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("케이스 85 — 같은 작품 다른 칸이나 다른 같이보기 작품이 쓰는 ID는 409")
    void rejectsUsedIds() {
      long titleId = fixtures.defaultFrieren();
      assertFails(
          () -> fixtures.setLink(titleId, 26, video(1), FRIEREN_NETFLIX),
          ErrorCode.NETFLIX_EPISODE_IN_USE);

      long other = fixtures.createTitle(show(1L, "다른 작품", episodes(1)));
      attach(other, 81_000_001L, List.of(81_799_001L), "MANUAL");
      assertFails(
          () -> fixtures.setLink(titleId, 26, 81_799_001L, FRIEREN_NETFLIX),
          ErrorCode.NETFLIX_EPISODE_IN_USE);
    }

    @Test
    @DisplayName("케이스 86 — 다른 ID가 든 칸은 409, 칸 그대로")
    void rejectsFilledCell() {
      long titleId = fixtures.linkedFrieren();

      assertFails(
          () -> fixtures.setLink(titleId, 5, 81_700_099L, FRIEREN_NETFLIX),
          ErrorCode.NETFLIX_EPISODE_IN_USE);

      assertThat(fixtures.linkOf(titleId, 5)).isEqualTo(video(5));
    }

    @Test
    @DisplayName(
        "케이스 87 — 같은 칸 자동 ID(owner null)는 MANUAL로, 사라진 자동 칸 옛 ID(owner null)는 출처 그대로 MANUAL로, 같은 직접 ID는 무변경")
    void promotesOwnLinksWithoutOwner() {
      long titleId = fixtures.defaultFrieren();
      long before = auditCount();

      CowatchTitleResult promoted = fixtures.setLink(titleId, 5, video(5), null);
      assertThat(promoted.episodes().get(4).linkSource()).isEqualTo("MANUAL");
      assertThat(auditCount()).isEqualTo(before + 1);

      CowatchTitleResult returned = fixtures.setLink(titleId, 25, video(25), null);
      CowatchTitleResult.Episode row25 = returned.episodes().get(24);
      assertThat(row25.netflixVideoId()).isEqualTo(video(25));
      assertThat(row25.linkSource()).isEqualTo("MANUAL");
      assertThat(row25.netflixTitleId()).as("출처 그대로").isEqualTo(FRIEREN_NETFLIX);
      assertThat(row25.goneVideoId()).isNull();
      assertThat(auditCount()).isEqualTo(before + 2);

      fixtures.setLink(titleId, 5, video(5), FRIEREN_NETFLIX);
      assertThat(auditCount()).as("같은 직접 링크는 무변경·이력 없음").isEqualTo(before + 2);
    }

    @Test
    @DisplayName(
        "케이스 87d — 사라진 직접 칸(goneVideoId 81799927)에 그 옛 ID(owner null)를 넣으면 출처 그대로 MANUAL 링크로 돌아오고 이력 link_set")
    void returnsGoneManualLinkWithoutOwner() {
      long titleId = fixtures.linkedFrieren();
      fixtures.execute(
          """
          UPDATE cowatch_episode SET netflix_video_id = NULL, gone_video_id = 81799927, link_source = 'MANUAL'
           WHERE cowatch_title_id = :id AND cumulative_number = 27
          """,
          Map.of("id", titleId));
      long before = auditCount();

      CowatchTitleResult result = fixtures.setLink(titleId, 27, 81_799_927L, null);

      CowatchTitleResult.Episode row27 = result.episodes().get(26);
      assertThat(row27.netflixVideoId()).isEqualTo(81_799_927L);
      assertThat(row27.linkSource()).isEqualTo("MANUAL");
      assertThat(row27.netflixTitleId()).isEqualTo(FRIEREN_NETFLIX);
      assertThat(fixtures.episodeRow(titleId, 27).get("gone_video_id")).isNull();
      assertThat(auditCount()).isEqualTo(before + 1);
      assertThat(lastAuditAction()).isEqualTo("cowatch_title.link_set");
    }

    @Test
    @DisplayName("케이스 88 — 붙은 작품이 없으면 422 NO_ATTACHED_TITLE")
    void rejectsWithoutAttachedTitle() {
      long titleId = fixtures.createTitle(frierenShow(3));

      assertReason(
          () -> fixtures.setLink(titleId, 1, video(1), FRIEREN_NETFLIX),
          NetflixRejectReason.NO_ATTACHED_TITLE);
    }

    @Test
    @DisplayName("케이스 90 — 남는 회차 ID를 직접 넣으면 leftoverVideoIds에서 빠진다")
    void removesLeftoverWhenLinked() {
      long titleId = fixtures.createTitle(frierenShow(38));
      attach(titleId, FRIEREN_NETFLIX, videos(1, 40), "WIKIDATA");
      fixtures.execute(
          "UPDATE cowatch_episode SET netflix_video_id = NULL, netflix_title_ref = NULL, link_source = NULL"
              + " WHERE cumulative_number = 38",
          Map.of());

      CowatchTitleResult result = fixtures.setLink(titleId, 38, video(40), FRIEREN_NETFLIX);

      assertThat(result.netflixTitles().getFirst().leftoverVideoIds()).containsExactly(video(39));
      assertThat(result.episodes().get(37).netflixVideoId()).isEqualTo(video(40));
    }
  }

  @Nested
  @DisplayName("링크 떼기")
  class ClearLink {

    @Test
    @DisplayName("케이스 91 — 자동 칸은 빈 칸·이력, 빈 칸은 무변경·이력 없음, 사라진 칸은 표시를 비우고 이력")
    void clearsLinks() {
      long titleId = fixtures.defaultFrieren();
      long before = auditCount();

      clear(titleId, 1);
      assertThat(fixtures.linkOf(titleId, 1)).isNull();
      assertThat(auditCount()).isEqualTo(before + 1);

      clear(titleId, 26);
      assertThat(auditCount()).isEqualTo(before + 1);

      clear(titleId, 25);
      assertThat(fixtures.episodeRow(titleId, 25).get("gone_video_id")).isNull();
      assertThat(fixtures.episodeRow(titleId, 25).get("netflix_title_ref")).isNull();
      assertThat(auditCount()).isEqualTo(before + 2);
      assertThat(lastAuditDetail()).contains("\"goneVideoId\": 81700025");
    }
  }

  @Nested
  @DisplayName("러닝타임")
  class Runtime {

    @Test
    @DisplayName("케이스 92 — 1,700은 MANUAL, null은 TMDB 1,680으로, TMDB 분도 없으면 값·출처 null")
    void updatesRuntime() {
      List<ShowEpisode> episodes = new ArrayList<>(frierenShow(2).episodes());
      episodes.set(1, CowatchFixtures.episode(1, 2, LocalDate.of(2023, 10, 6), null));
      long titleId = fixtures.createTitle(CowatchFixtures.withEpisodes(frierenShow(2), episodes));

      CowatchTitleResult manual = runtime(titleId, 1, IntNode.valueOf(1_700));
      assertThat(manual.episodes().get(0).runtimeSec()).isEqualTo(1_700);
      assertThat(manual.episodes().get(0).runtimeSource()).isEqualTo("MANUAL");

      CowatchTitleResult reverted = runtime(titleId, 1, NullNode.getInstance());
      assertThat(reverted.episodes().get(0).runtimeSec()).isEqualTo(1_680);
      assertThat(reverted.episodes().get(0).runtimeSource()).isEqualTo("TMDB");

      runtime(titleId, 2, IntNode.valueOf(1_500));
      CowatchTitleResult cleared = runtime(titleId, 2, NullNode.getInstance());
      assertThat(cleared.episodes().get(1).runtimeSec()).isNull();
      assertThat(cleared.episodes().get(1).runtimeSource()).isNull();
    }

    @Test
    @DisplayName("케이스 94 — MANUAL 1,700 → 1,700은 무변경·이력 없음, TMDB 1,680 → 1,680은 MANUAL로·이력")
    void sameValueRules() {
      long titleId = fixtures.createTitle(frierenShow(2));
      long before = auditCount();

      runtime(titleId, 1, IntNode.valueOf(1_680));
      assertThat(fixtures.episodeRow(titleId, 1).get("runtime_source")).isEqualTo("MANUAL");
      assertThat(auditCount()).isEqualTo(before + 1);

      runtime(titleId, 2, IntNode.valueOf(1_700));
      runtime(titleId, 2, IntNode.valueOf(1_700));
      assertThat(auditCount()).isEqualTo(before + 2);
      assertThat(lastAuditDetail())
          .contains("\"from\": {\"runtimeSec\": 1680, \"runtimeSource\": \"TMDB\"}")
          .contains("\"to\": {\"runtimeSec\": 1700, \"runtimeSource\": \"MANUAL\"}");
    }
  }

  @Nested
  @DisplayName("경로 오류")
  class PathErrors {

    @Test
    @DisplayName("케이스 7 — 없는·지운 작품은 조회·러닝타임·삭제 모두 404 cowatch-title-not-found")
    void rejectsMissingTitle() {
      long titleId = fixtures.createTitle(frierenShow(2));
      long episodeId = fixtures.episodeId(titleId, 1);
      titleService.delete(new DeleteCowatchTitleCommand(titleId, ACTOR));

      for (long missing : List.of(titleId, 999_999L)) {
        assertFails(() -> titleService.detail(missing), ErrorCode.COWATCH_TITLE_NOT_FOUND);
        assertFails(
            () ->
                titleService.updateRuntime(
                    new UpdateRuntimeCommand(missing, episodeId, IntNode.valueOf(1_700), ACTOR)),
            ErrorCode.COWATCH_TITLE_NOT_FOUND);
        assertFails(
            () -> titleService.delete(new DeleteCowatchTitleCommand(missing, ACTOR)),
            ErrorCode.COWATCH_TITLE_NOT_FOUND);
      }
    }

    @Test
    @DisplayName(
        "케이스 8 — 다른 작품 회차·우리 회차 ID(4127)는 러닝타임·링크 PUT·DELETE 모두 404 cowatch-episode-not-found")
    void rejectsForeignEpisode() {
      long titleId = fixtures.linkedFrieren();
      long other = fixtures.createTitle(show(1L, "다른 작품", episodes(1)));
      long foreignEpisode = fixtures.episodeId(other, 1);

      for (long episodeId : List.of(foreignEpisode, 4_127L)) {
        assertFails(
            () ->
                titleService.updateRuntime(
                    new UpdateRuntimeCommand(titleId, episodeId, IntNode.valueOf(1_700), ACTOR)),
            ErrorCode.COWATCH_EPISODE_NOT_FOUND);
        assertFails(
            () ->
                collectService.setNetflixLink(
                    new SetNetflixLinkCommand(
                        titleId,
                        episodeId,
                        IntNode.valueOf(81_700_099),
                        LongNode.valueOf(FRIEREN_NETFLIX),
                        CowatchFixtures.EXTENSION_VERSION,
                        ACTOR)),
            ErrorCode.COWATCH_EPISODE_NOT_FOUND);
        assertFails(
            () -> titleService.clearLink(new ClearNetflixLinkCommand(titleId, episodeId, ACTOR)),
            ErrorCode.COWATCH_EPISODE_NOT_FOUND);
      }
    }
  }

  @Test
  @DisplayName("케이스 53 — 미리 모으기·끼우기·직접 넣기가 400·409·422로 거부돼도 lastError·lastCollected는 그대로")
  void keepsFailureMarksOnRejectedUploads() {
    long titleId = fixtures.defaultFrieren();
    fixtures.execute(
        """
        UPDATE cowatch_title SET last_error_stage = 'TMDB', last_error_code = 'tmdb-unavailable',
               last_error_message = 'down' WHERE id = :id
        """,
        Map.of("id", titleId));

    assertFails(
        () ->
            collectService.netflixPreview(
                new NetflixPreviewQuery(
                    titleId,
                    netflix(81_000_009L, "다른 작품", List.of(0L)),
                    CowatchFixtures.EXTENSION_VERSION)),
        ErrorCode.INVALID_REQUEST);
    assertFails(
        () ->
            fixtures.attach(
                titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)), "WIKIDATA"),
        ErrorCode.NETFLIX_TITLE_ALREADY_ATTACHED);
    assertFails(
        () -> fixtures.setLink(titleId, 26, video(1), FRIEREN_NETFLIX),
        ErrorCode.NETFLIX_EPISODE_IN_USE);
    assertReason(
        () -> fixtures.setLink(titleId, 26, video(26), 81_999_999L),
        NetflixRejectReason.OTHER_TITLE);

    CowatchTitleResult result = titleService.detail(titleId);
    assertThat(result.lastError().code()).isEqualTo("tmdb-unavailable");
    assertThat(result.lastCollectedAt()).isEqualTo(NOW);
  }

  private NetflixCollectResult attach(
      long titleId, long netflixId, List<Long> ids, String foundBy) {
    return fixtures.attach(titleId, netflix(netflixId, "넷플릭스 " + netflixId, ids), foundBy);
  }

  private void clear(long titleId, int cumulative) {
    titleService.clearLink(
        new ClearNetflixLinkCommand(titleId, fixtures.episodeId(titleId, cumulative), ACTOR));
  }

  private CowatchTitleResult runtime(
      long titleId, int cumulative, tools.jackson.databind.JsonNode value) {
    return titleService.updateRuntime(
        new UpdateRuntimeCommand(titleId, fixtures.episodeId(titleId, cumulative), value, ACTOR));
  }

  private static void assertReason(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, NetflixRejectReason reason) {
    org.assertj.core.api.Assertions.assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NETFLIX_INPUT_REJECTED);
              assertThat(exception.getProperties()).containsEntry("reason", reason.name());
            });
  }

  private static List<ShowEpisode> episodes(int count) {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int n = 1; n <= count; n++) {
      episodes.add(CowatchFixtures.episode(1, n, LocalDate.of(2024, 1, 1).plusWeeks(n - 1), 24));
    }
    return episodes;
  }

  private static List<Long> ids(long first, int count) {
    List<Long> ids = new ArrayList<>();
    for (int n = 0; n < count; n++) {
      ids.add(first + n);
    }
    return ids;
  }

  private String lastAuditDetail() {
    return adminDb
        .sql("SELECT detail::text FROM admin_audit_log ORDER BY id DESC LIMIT 1")
        .query(String.class)
        .single();
  }

  private String lastAuditAction() {
    return adminDb
        .sql("SELECT action FROM admin_audit_log ORDER BY id DESC LIMIT 1")
        .query(String.class)
        .single();
  }
}
