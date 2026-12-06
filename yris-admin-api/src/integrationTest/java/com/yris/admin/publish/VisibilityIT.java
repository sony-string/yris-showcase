package com.yris.admin.publish;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.blocklayout.dto.interdomain.query.AdminEpisodeListQuery;
import com.yris.admin.blocklayout.dto.interdomain.result.AdminEpisodePageResult;
import com.yris.admin.blocklayout.service.BlockLayoutReadService;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.publish.dto.interdomain.command.UpdateAnimeVisibilityCommand;
import com.yris.admin.publish.dto.interdomain.command.UpdateEpisodeVisibilityCommand;
import com.yris.admin.publish.dto.interdomain.result.VisibilityResult;
import com.yris.admin.publish.exception.PublishException;
import com.yris.admin.publish.service.VisibilityService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 공개 축을 <strong>실제 두 표면 위에서</strong> 돌린다.
 *
 * <p>이 슬라이스의 값이 «한 축을 바꿔도 다른 축이 안 바뀐다»라(FR-17 · SD-6) 두 축의 실제 행이 함께 있어야만 확인된다. 「사라질 게시본 건수」도 계약 표면을
 * 세는 값이라 목으로는 모수가 맞는지 알 수 없다.
 */
@PostgresSpringBootTest
class VisibilityIT {

  private static final String OPENED = "opened";
  private static final String CLOSED = "closed";
  private static final String KO = "ko";

  @Autowired private VisibilityService visibilityService;

  @Autowired private BlockLayoutReadService blockLayoutReadService;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearBothDatabases() {
    PublishFixtures.clear(guideGen());
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Nested
  @DisplayName("작품 축")
  class AnimeAxis {

    /** 케이스 53·56 — 작품 축 하나만 바뀌고 회차 축은 전량 그대로다(FR-13 · SC-6). */
    @Test
    @DisplayName("작품을 숨겨도 회차 축은 한 행도 바뀌지 않는다")
    void hidingTheAnimeDoesNotTouchEpisodes() {
      long animeId = loadedAnime(12);

      visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, CLOSED));

      assertThat(animeStatus(animeId)).isEqualTo(CLOSED);
      assertThat(episodeStatuses(animeId)).containsOnly(OPENED);
    }

    /** 케이스 54 — 「사라질 게시본」의 모수는 경계가 아니라 작품 전체다(ARCH §4.1 · US-4.1). */
    @Test
    @DisplayName("사라질 게시본 건수는 작품 전체의 게시 중 뷰 수다")
    void impactCountSpansTheWholeAnime() {
      long animeId = loadedAnime(12);
      publishedView(animeId, 7, KO, "episode-summary");
      publishedView(animeId, 12, KO, "episode-summary");
      publishedView(animeId, 12, "en", "episode-summary");
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, "clue-board");

      VisibilityResult result = visibilityService.read(animeId);

      assertThat(result.status()).isEqualTo(OPENED);
      assertThat(result.publishedViewCount()).as("경계를 가리지 않는다").isEqualTo(3);
    }

    /** 케이스 58 — 다시 열면 숨기기 전 회차별 값이 그대로다(US-4.3 · SC-6). */
    @Test
    @DisplayName("다시 공개하면 숨기기 전 회차별 값이 그대로 돌아온다")
    void reopeningRestoresThePreviousEpisodeState() {
      long animeId = loadedAnime(5);
      long hidden = episodeIdOf(animeId, 3);
      visibilityService.updateEpisode(new UpdateEpisodeVisibilityCommand(animeId, hidden, CLOSED));

      visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, CLOSED));
      visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, OPENED));

      assertThat(episodeStatus(hidden)).as("가려 둔 회차는 가려진 채로 돌아온다").isEqualTo(CLOSED);
      assertThat(episodeStatuses(animeId)).filteredOn(OPENED::equals).hasSize(4);
    }

    /** 케이스 59 — 같은 값으로 다시 불러도 결과가 같다. */
    @Test
    @DisplayName("같은 값으로 다시 눌러도 결과가 같다")
    void toggleIsIdempotent() {
      long animeId = loadedAnime(3);

      visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, CLOSED));
      visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, CLOSED));

      assertThat(animeStatus(animeId)).isEqualTo(CLOSED);
    }
  }

  @Nested
  @DisplayName("공개 전 제목 확인")
  class TitleGuard {

    /** 케이스 80 — 영어 제목이 빈 작품은 열리지 않고 상태가 그대로다(FR-19 · SD-14). */
    @Test
    @DisplayName("영어 제목이 비면 409 anime-title-missing이고 닫힌 채 그대로다")
    void rejectsMissingEnglish() {
      long animeId = loadedAnime(3);
      visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, CLOSED));
      titles(animeId, "진격의 거인", null);

      PublishException failure =
          failureOf(
              () ->
                  visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, OPENED)));

      assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ANIME_TITLE_MISSING);
      assertThat(failure.getProperties()).containsEntry("missingLanguages", List.of("en"));
      assertThat(animeStatus(animeId)).isEqualTo(CLOSED);
    }

    /** 케이스 81 — 두 언어가 다 비면 ko → en 순서로 싣는다. */
    @Test
    @DisplayName("두 언어가 다 비면 missingLanguages가 [ko, en]이다")
    void listsBothMissingLanguagesInOrder() {
      long animeId = loadedAnime(3);
      visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, CLOSED));
      titles(animeId, null, null);

      PublishException failure =
          failureOf(
              () ->
                  visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, OPENED)));

      assertThat(failure.getProperties()).containsEntry("missingLanguages", List.of("ko", "en"));
    }

    /** 케이스 83 — 닫기는 제목을 보지 않는다. 제목 빈 채 열린 작품을 내리는 탈출구다. */
    @Test
    @DisplayName("닫기는 제목이 비어도 통과한다")
    void closingIgnoresTitles() {
      long animeId = loadedAnime(3);
      titles(animeId, null, "Attack on Titan");

      visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, CLOSED));

      assertThat(animeStatus(animeId)).isEqualTo(CLOSED);
    }

    /** 케이스 85 — 이미 열린 작품에 다시 opened를 보내도 제목이 비면 거절이고 상태는 그대로다. */
    @Test
    @DisplayName("이미 공개된 작품도 제목이 비면 opened 재요청이 409다")
    void rejectsReopenRequestOnOpenedAnimeWithoutTitle() {
      long animeId = loadedAnime(3);
      titles(animeId, "진격의 거인", null);

      PublishException failure =
          failureOf(
              () ->
                  visibilityService.updateAnime(new UpdateAnimeVisibilityCommand(animeId, OPENED)));

      assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ANIME_TITLE_MISSING);
      assertThat(animeStatus(animeId)).isEqualTo(OPENED);
    }
  }

  @Nested
  @DisplayName("회차 축")
  class EpisodeAxis {

    /** 케이스 55·57 — 그 회차만 바뀌고 작품 축은 그대로다(FR-17 · US-5.4). */
    @Test
    @DisplayName("회차를 가려도 그 회차만 바뀌고 작품 축은 그대로다")
    void hidingAnEpisodeTouchesNothingElse() {
      long animeId = loadedAnime(12);
      long target = episodeIdOf(animeId, 7);

      visibilityService.updateEpisode(new UpdateEpisodeVisibilityCommand(animeId, target, CLOSED));

      assertThat(episodeStatus(target)).isEqualTo(CLOSED);
      assertThat(animeStatus(animeId)).isEqualTo(OPENED);
      assertThat(episodeStatuses(animeId)).filteredOn(CLOSED::equals).hasSize(1);
    }

    /** 케이스 62 — 남의 작품의 회차는 «없다»와 같은 거절이다. */
    @Test
    @DisplayName("다른 작품의 회차를 짚으면 404 episode-not-found다")
    void foreignEpisodeIsNotFound() {
      long owner = loadedAnime(3);
      long stranger = loadedAnime(3);
      long foreignEpisode = episodeIdOf(stranger, 1);

      PublishException failure =
          failureOf(
              () ->
                  visibilityService.updateEpisode(
                      new UpdateEpisodeVisibilityCommand(owner, foreignEpisode, CLOSED)));

      assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.EPISODE_NOT_FOUND);
      assertThat(episodeStatus(foreignEpisode)).as("남의 회차는 손대지 않는다").isEqualTo(OPENED);
    }

    /** 케이스 63 — 어휘 밖 값은 DB에 닿기 전에 막힌다. 작품 축에는 DB CHECK가 없어 이 판정이 유일한 가드다. */
    @Test
    @DisplayName("어휘 밖 상태 값은 400이고 DB에 닿지 않는다")
    void unknownStatusNeverReachesTheDatabase() {
      long animeId = loadedAnime(3);

      assertThat(
              failureOf(
                      () ->
                          visibilityService.updateAnime(
                              new UpdateAnimeVisibilityCommand(animeId, "OPENED")))
                  .getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
      assertThat(
              failureOf(
                      () ->
                          visibilityService.updateAnime(
                              new UpdateAnimeVisibilityCommand(animeId, "deleted")))
                  .getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
      assertThat(animeStatus(animeId)).isEqualTo(OPENED);
    }
  }

  @Nested
  @DisplayName("회차 목록 가산")
  class EpisodeListField {

    /** 케이스 60 — 필드 하나가 늘고 기존 여섯은 이름·형태·순서가 그대로다(FDH-145 소유 접촉). */
    @Test
    @DisplayName("회차 목록에 노출 상태가 가산되고 기존 필드는 그대로다")
    void listGainsPublishStatusWithoutBreakingExistingFields() {
      long animeId = loadedAnime(3);
      long target = episodeIdOf(animeId, 2);
      visibilityService.updateEpisode(new UpdateEpisodeVisibilityCommand(animeId, target, CLOSED));

      List<AdminEpisodePageResult.Row> rows = listEpisodes(animeId, null).items();

      assertThat(rows).hasSize(3);
      assertThat(rows.getFirst().absoluteNumber()).isEqualTo(1);
      assertThat(rows.getFirst().seasonNumber()).isEqualTo(1);
      assertThat(rows.getFirst().overridden()).isFalse();
      assertThat(rows)
          .extracting(AdminEpisodePageResult.Row::publishStatus)
          .containsExactly(OPENED, CLOSED, OPENED);
    }

    /** 케이스 61 — 200화 작품에서도 페이지네이션으로 전 회차에 도달한다(US-5.3). */
    @Test
    @DisplayName("200화 작품도 페이지를 넘겨 전 회차에 도달한다")
    void paginationReachesEveryEpisode() {
      long animeId = loadedAnime(200);
      long last = episodeIdOf(animeId, 200);
      visibilityService.updateEpisode(new UpdateEpisodeVisibilityCommand(animeId, last, CLOSED));

      AdminEpisodePageResult firstPage = listEpisodes(animeId, "1");
      AdminEpisodePageResult lastPage = listEpisodes(animeId, "4");

      assertThat(firstPage.totalCount()).isEqualTo(200);
      assertThat(firstPage.items())
          .allSatisfy(row -> assertThat(row.publishStatus()).isEqualTo(OPENED));
      assertThat(lastPage.items().getLast().absoluteNumber()).isEqualTo(200);
      assertThat(lastPage.items().getLast().publishStatus()).isEqualTo(CLOSED);
    }
  }

  private AdminEpisodePageResult listEpisodes(long animeId, String page) {
    return blockLayoutReadService.listEpisodes(
        animeId, new AdminEpisodeListQuery(page, "50", null, null));
  }

  private static PublishException failureOf(Runnable call) {
    try {
      call.run();
    } catch (PublishException failure) {
      return failure;
    }
    throw new AssertionError("호출이 실패하지 않았다 — 오류 코드를 확인할 수 없다");
  }

  private long loadedAnime(int count) {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    titles(animeId, "진격의 거인", "Attack on Titan");
    long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
    BlockLayoutFixtures.insertEpisodes(core(), animeId, seasonId, 1, count);
    PublishFixtures.markMetaPublished(core(), animeId);
    core()
        .sql("UPDATE anime SET publish_status = 'opened' WHERE id = :a")
        .param("a", animeId)
        .update();
    return animeId;
  }

  /** 작품 제목 번역 행의 한·영 값을 바꾼다. 공개 전환은 두 값이 다 있어야 통과한다(SD-14). */
  private void titles(long animeId, String ko, String en) {
    core()
        .sql(
            """
            UPDATE translation SET ko_text = :ko, en_text = :en
             WHERE id = (SELECT title_translation_id FROM anime WHERE id = :a)
            """)
        .param("ko", ko)
        .param("en", en)
        .param("a", animeId)
        .update();
  }

  private void publishedView(long animeId, int boundaryN, String lang, String blockType) {
    PublishFixtures.insertView(
        guideGen(),
        animeId,
        boundaryN,
        lang,
        blockType,
        PublishFixtures.PUBLISHED,
        PublishFixtures.DEFAULT_PAYLOAD,
        Instant.now(),
        null);
  }

  private String animeStatus(long animeId) {
    return core()
        .sql("SELECT publish_status FROM anime WHERE id = :a")
        .param("a", animeId)
        .query(String.class)
        .single();
  }

  private String episodeStatus(long episodeId) {
    return core()
        .sql("SELECT publish_status FROM episode WHERE id = :e")
        .param("e", episodeId)
        .query(String.class)
        .single();
  }

  private List<String> episodeStatuses(long animeId) {
    return core()
        .sql("SELECT publish_status FROM episode WHERE anime_id = :a ORDER BY absolute_number")
        .param("a", animeId)
        .query(String.class)
        .list();
  }

  private long episodeIdOf(long animeId, int absoluteNumber) {
    return core()
        .sql("SELECT id FROM episode WHERE anime_id = :a AND absolute_number = :n")
        .param("a", animeId)
        .param("n", absoluteNumber)
        .query(Long.class)
        .single();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
