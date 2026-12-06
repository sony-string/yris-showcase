package com.yris.admin.publish;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.animemeta.AnimeMetaFixtures;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.core.repository.EpisodeRepository;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.publish.dto.interdomain.command.PublishMetaCommand;
import com.yris.admin.publish.dto.interdomain.result.MetaPublishResult;
import com.yris.admin.publish.exception.PublishException;
import com.yris.admin.publish.service.MetaPublishService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 메타 게시를 <strong>두 논리 DB의 실제 행 위에서</strong> 돌린다.
 *
 * <p>이 기능의 값이 «계약이 아는 것과 서빙 축이 아는 것을 맞춰 본다»라 목으로는 아무것도 확인되지 않는다. 특히 <strong>작품 단위
 * 원자성</strong>(D-6)과 <strong>재실행은 더하기만 한다</strong>(FR-7)는 실제 트랜잭션과 실제 제약 위에서만 성립한다.
 *
 * <p>롤백을 보는 두 케이스는 <strong>강제 실패를 심는다</strong>. 정상 경로를 흉내로 대신하면 «롤백이 실제로 일어나는가»가 아니라 «우리 코드가 예외를
 * 던지는가»만 확인된다.
 */
@PostgresSpringBootTest
class MetaPublishIT {

  private static final String SUMMARY_TITLE_KO = "해적왕이 될 남자";

  @Autowired private MetaPublishService metaPublishService;

  @MockitoSpyBean private EpisodeRepository episodeRepository;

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
  @DisplayName("첫 적재")
  class FirstLoad {

    /** 케이스 18·19 — 시즌·회차·제목이 서고 통산 번호가 파이프라인 값 그대로 붙는다(D-4). */
    @Test
    @DisplayName("시즌·회차·제목을 적재하고 통산 번호를 그대로 붙인다")
    void loadsSeasonEpisodesAndTitles() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 12);
      PublishFixtures.setEpisodeTitles(guideGen(), animeId, 1, "Romance Dawn", SUMMARY_TITLE_KO);

      MetaPublishResult result = publish(animeId);

      assertThat(result.metaPublishedAt()).isNotNull();
      assertThat(result.addedSeasonCount()).isEqualTo(1);
      assertThat(result.addedEpisodeCount()).isEqualTo(12);
      assertThat(result.addedTranslationCount()).isEqualTo(12);
      assertThat(absoluteNumbers(animeId)).containsExactlyElementsOf(range(1, 12));
      assertThat(seasonNumbers(animeId)).containsExactly(1);
      assertThat(episodeTitle(animeId, 1)).containsEntry("ko_text", SUMMARY_TITLE_KO);
      assertThat(episodeTitle(animeId, 1)).containsEntry("en_text", "Romance Dawn");
      assertThat(metaPublishedAt(animeId)).isNotNull();
    }

    /** 케이스 20 — 제목 4축 중 셋만 열이 있다. 로마자는 버려진다(ARCH §4.1). */
    @Test
    @DisplayName("작품 제목은 ko·en·jp 세 열만 채우고 로마자는 싣지 않는다")
    void mapsThreeTitleAxesAndDropsRomaji() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 1);
      GuideGenJobFixtures.insertAnimeMeta(
          guideGen(), animeId, "원피스", "ONE PIECE (romaji)", "ONE PIECE", "ワンピース");

      publish(animeId);

      Map<String, Object> title = animeTitle(animeId);
      assertThat(title).containsEntry("ko_text", "원피스");
      assertThat(title).containsEntry("en_text", "ONE PIECE");
      assertThat(title).containsEntry("jp_text", "ワンピース");
      assertThat(title.values()).doesNotContain("ONE PIECE (romaji)");
    }

    /** 케이스 21 — 제목이 하나도 없어도 번역 행은 선다(D-44 — 포인터와 행이 한 트랜잭션이다). */
    @Test
    @DisplayName("제목이 둘 다 비어도 번역 행이 서고 세 열이 전부 비어 있다")
    void mintsTranslationRowEvenWithoutAnyTitle() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 1);

      publish(animeId);

      Map<String, Object> title = episodeTitle(animeId, 1);
      assertThat(title).isNotNull();
      assertThat(title.get("ko_text")).isNull();
      assertThat(title.get("en_text")).isNull();
      assertThat(title.get("jp_text")).isNull();
    }
  }

  @Nested
  @DisplayName("재실행")
  class Rerun {

    /** 케이스 22 — 늘어난 것만 들어가고 기존 행·번호는 그대로다(SC-3). */
    @Test
    @DisplayName("재실행은 늘어난 회차만 적재하고 기존 행을 건드리지 않는다")
    void rerunOnlyAddsWhatIsNew() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 12);
      publish(animeId);
      List<Long> episodeIdsBefore = episodeIds(animeId);

      collectSeasonRange(animeId, 1, 13, 3, 13);
      MetaPublishResult result = publish(animeId);

      assertThat(result.addedEpisodeCount()).isEqualTo(3);
      assertThat(result.addedSeasonCount()).isZero();
      assertThat(absoluteNumbers(animeId)).containsExactlyElementsOf(range(1, 15));
      assertThat(episodeIds(animeId)).startsWith(episodeIdsBefore.toArray(Long[]::new));
    }

    /** 케이스 24 — 시즌 2가 확보되면 그 시즌만 신설되고 시즌 1과 그 회차는 그대로다. */
    @Test
    @DisplayName("새 시즌만 신설하고 기존 시즌과 그 회차는 불변이다")
    void rerunAddsOnlyTheNewSeason() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 12);
      publish(animeId);

      collectSeasonRange(animeId, 2, 13, 5, 1);
      MetaPublishResult result = publish(animeId);

      assertThat(result.addedSeasonCount()).isEqualTo(1);
      assertThat(result.addedEpisodeCount()).isEqualTo(5);
      assertThat(seasonNumbers(animeId)).containsExactly(1, 2);
      assertThat(absoluteNumbers(animeId)).containsExactlyElementsOf(range(1, 17));
      assertThat(inSeasonNumbers(animeId, 2)).containsExactly(1, 2, 3, 4, 5);
    }

    /** 케이스 25 — 늘어난 것이 없어도 시각은 갱신된다. */
    @Test
    @DisplayName("증가분이 0이어도 적재 시각은 갱신된다")
    void rerunWithoutGrowthStillStampsTheTime() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 12);
      publish(animeId);
      Object before = metaPublishedAt(animeId);

      MetaPublishResult result = publish(animeId);

      assertThat(result.addedSeasonCount()).isZero();
      assertThat(result.addedEpisodeCount()).isZero();
      assertThat(result.addedTranslationCount()).isZero();
      assertThat(metaPublishedAt(animeId)).isNotEqualTo(before);
    }

    /** 케이스 23·26 — 값이 든 열은 건드리지 않는다. 수기 교정이 살아남는 근거다(SC-3). */
    @Test
    @DisplayName("작품 제목은 비어 있는 언어 열만 채운다")
    void fillsOnlyEmptyTitleColumns() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 1);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), animeId, "수집된 한국어", null, "ENGLISH", "日本語");
      core()
          .sql(
              """
              UPDATE translation SET ko_text = '사람이 고친 제목'
               WHERE id = (SELECT title_translation_id FROM anime WHERE id = :animeId)
              """)
          .param("animeId", animeId)
          .update();

      publish(animeId);

      Map<String, Object> title = animeTitle(animeId);
      assertThat(title).containsEntry("ko_text", "사람이 고친 제목");
      assertThat(title).containsEntry("en_text", "ENGLISH");
      assertThat(title).containsEntry("jp_text", "日本語");
    }
  }

  @Nested
  @DisplayName("거부")
  class Rejection {

    /** 케이스 27 — 시즌 보간에 실패한 회차 묶음이 있으면 작품 통째로 거부한다(검사 ①). */
    @Test
    @DisplayName("시즌 미확보 묶음이 있으면 409 season-axis-unresolved다")
    void unassignedSeasonBlocksTheWholeAnime() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 3);
      PublishFixtures.insertEpisodeAxis(guideGen(), animeId, 4, null, null);
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 4, null, null);

      assertThat(errorOf(animeId)).isEqualTo(ErrorCode.SEASON_AXIS_UNRESOLVED);
    }

    /** 케이스 33 — 저장된 통산 번호가 지금 수집분과 어긋나면 거부한다(D-4). */
    @Test
    @DisplayName("저장된 통산 번호가 어긋나면 409 absolute-number-conflict다")
    void shiftedOrdinalIsRejected() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 3);
      publish(animeId);

      // 시즌 앞머리에 특별편이 하나 끼어들어 시즌 내 번호가 전부 한 칸 밀렸다 — 통산 번호는 그대로인데
      // 같은 회차가 가리키는 좌표가 달라진 상태다. 서버가 스스로 고치면 게시본 키의 N과 갈린다.
      guideGen().sql("DELETE FROM episode_axis WHERE anime_id = :a").param("a", animeId).update();
      guideGen()
          .sql("DELETE FROM anime_meta_episode WHERE anime_id = :a")
          .param("a", animeId)
          .update();
      collectSeasonRange(animeId, 1, 1, 4, 2);

      PublishException failure = failureOf(animeId);
      assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ABSOLUTE_NUMBER_CONFLICT);
      assertThat(failure.getMessage()).contains("stored episode");
    }

    /** 케이스 34 — 거부는 무흔적이다. 행도 시각도 남지 않는다. */
    @Test
    @DisplayName("거부된 실행은 행도 시각도 남기지 않는다")
    void rejectionLeavesNoTrace() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 3);
      PublishFixtures.insertEpisodeAxis(guideGen(), animeId, 4, null, null);
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 4, null, null);

      errorOf(animeId);

      assertThat(absoluteNumbers(animeId)).isEmpty();
      assertThat(seasonNumbers(animeId)).isEmpty();
      assertThat(translationCount()).isEqualTo(1); // 작품 등록이 만든 빈 제목 행 하나뿐
      assertThat(metaPublishedAt(animeId)).isNull();
    }

    /** 서빙 축에 없는 작품. */
    @Test
    @DisplayName("작품이 없으면 404다")
    void missingAnimeIsNotFound() {
      assertThat(errorOf(999_999L)).isEqualTo(ErrorCode.ANIME_NOT_FOUND);
    }
  }

  @Nested
  @DisplayName("원자성")
  class Atomicity {

    /**
     * 케이스 35·37 — 회차 INSERT 중간에 실패하면 <strong>그 실행분 전량</strong>이 롤백된다.
     *
     * <p>번역 행까지 함께 사라지는 것이 D-44가 요구하는 형태다. 경계가 갈리면 아무도 안 가리키는 번역 행이 남는다.
     *
     * <p>강제 실패를 심는다 — 정상 경로를 흉내로 대신하면 «롤백이 실제로 일어나는가»가 아니라 «우리 코드가 예외를 던지는가»만 확인된다.
     */
    @Test
    @DisplayName("적재 도중 실패하면 회차·번역·시각이 함께 롤백된다")
    void midFlightFailureRollsBackEverything() {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 5);
      long translationsBefore = translationCount();

      // 세 번째 회차의 저장만 끊는다. 스텁을 인자로 좁히면 나머지 호출은 스파이가 진짜를 그대로 부르므로,
      // 앞선 두 회차와 그 번역 행은 실제로 INSERT된 뒤 롤백된다 — 그것이 이 케이스가 보려는 상태다.
      Mockito.doThrow(new IllegalStateException("강제 실패 — 세 번째 회차에서 끊는다"))
          .when(episodeRepository)
          .save(Mockito.argThat(episode -> episode != null && episode.getAbsoluteNumber() == 3));

      try {
        publish(animeId);
      } catch (IllegalStateException expected) {
        // 강제로 심은 실패다 — 여기서 잡고 남은 흔적을 본다.
      }

      assertThat(absoluteNumbers(animeId)).as("회차가 하나도 남지 않는다").isEmpty();
      assertThat(seasonNumbers(animeId)).as("시즌도 함께 사라진다").isEmpty();
      assertThat(translationCount()).as("번역 행도 함께 롤백된다(D-44)").isEqualTo(translationsBefore);
      assertThat(metaPublishedAt(animeId)).as("시각은 찍히지 않는다").isNull();
    }

    /** 케이스 36 — 같은 작품을 동시에 올려도 중복 시즌·회차가 생기지 않는다(D-6 · D-9). */
    @Test
    @DisplayName("같은 작품 동시 실행에서 중복 시즌·회차가 생기지 않는다")
    void concurrentRunsDoNotDuplicate() throws Exception {
      long animeId = registeredAnime();
      collectSeason(animeId, 1, 1, 12);

      Callable<Boolean> run =
          () -> {
            try {
              publish(animeId);
              return true;
            } catch (RuntimeException conflict) {
              return false;
            }
          };
      try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
        List<Future<Boolean>> outcomes = pool.invokeAll(List.of(run, run));
        assertThat(outcomes.stream().map(MetaPublishIT::valueOf).filter(Boolean::booleanValue))
            .as("적어도 한쪽은 통째로 성공한다")
            .isNotEmpty();
      }

      assertThat(absoluteNumbers(animeId)).containsExactlyElementsOf(range(1, 12));
      assertThat(seasonNumbers(animeId)).containsExactly(1);
    }
  }

  private static Boolean valueOf(Future<Boolean> future) {
    try {
      return future.get();
    } catch (Exception failure) {
      throw new IllegalStateException(failure);
    }
  }

  private MetaPublishResult publish(long animeId) {
    return metaPublishService.publish(new PublishMetaCommand(animeId));
  }

  private ErrorCode errorOf(long animeId) {
    return failureOf(animeId).getErrorCode();
  }

  private PublishException failureOf(long animeId) {
    try {
      publish(animeId);
    } catch (PublishException failure) {
      return failure;
    }
    throw new AssertionError("메타 게시가 실패하지 않았다 — 오류 코드를 확인할 수 없다");
  }

  /** 서빙 축에 작품 행만 있는 상태 — 등록 직후의 모습이다. */
  private long registeredAnime() {
    return BlockLayoutFixtures.insertAnime(core());
  }

  /** 시즌 하나가 통째로 수집된 상태 — 회차 축과 메타 회차 행을 함께 세운다. */
  private void collectSeason(long animeId, int season, int firstOrdinal, int count) {
    collectSeasonRange(animeId, season, firstOrdinal, count, 1);
  }

  /**
   * 시즌 구간 하나.
   *
   * @param firstInSeasonNo 그 구간이 시즌 안에서 시작하는 번호 — 이어 붙이는 재실행이 쓴다
   */
  private void collectSeasonRange(
      long animeId, int season, int firstOrdinal, int count, int firstInSeasonNo) {
    for (int index = 0; index < count; index++) {
      PublishFixtures.insertEpisodeAxis(
          guideGen(), animeId, firstOrdinal + index, season, firstInSeasonNo + index);
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, firstOrdinal + index, null, null);
    }
  }

  private List<Integer> absoluteNumbers(long animeId) {
    return core()
        .sql("SELECT absolute_number FROM episode WHERE anime_id = :a ORDER BY absolute_number")
        .param("a", animeId)
        .query(Integer.class)
        .list();
  }

  private List<Long> episodeIds(long animeId) {
    return core()
        .sql("SELECT id FROM episode WHERE anime_id = :a ORDER BY absolute_number")
        .param("a", animeId)
        .query(Long.class)
        .list();
  }

  private List<Integer> seasonNumbers(long animeId) {
    return core()
        .sql("SELECT season_number FROM season WHERE anime_id = :a ORDER BY season_number")
        .param("a", animeId)
        .query(Integer.class)
        .list();
  }

  private List<Integer> inSeasonNumbers(long animeId, int seasonNumber) {
    return core()
        .sql(
            """
            SELECT e.episode_number FROM episode e
              JOIN season s ON s.id = e.season_id
             WHERE e.anime_id = :a AND s.season_number = :s
             ORDER BY e.episode_number
            """)
        .param("a", animeId)
        .param("s", seasonNumber)
        .query(Integer.class)
        .list();
  }

  private Object metaPublishedAt(long animeId) {
    return core()
        .sql("SELECT meta_published_at FROM anime WHERE id = :a")
        .param("a", animeId)
        .query(java.time.Instant.class)
        .optional()
        .orElse(null);
  }

  private long translationCount() {
    return core().sql("SELECT count(*) FROM translation").query(Long.class).single();
  }

  private Map<String, Object> animeTitle(long animeId) {
    return core()
        .sql(
            """
            SELECT t.ko_text, t.en_text, t.jp_text FROM translation t
              JOIN anime a ON a.title_translation_id = t.id
             WHERE a.id = :a
            """)
        .param("a", animeId)
        .query()
        .singleRow();
  }

  private Map<String, Object> episodeTitle(long animeId, int absoluteNumber) {
    return core()
        .sql(
            """
            SELECT t.ko_text, t.en_text, t.jp_text FROM translation t
              JOIN episode e ON e.title_translation_id = t.id
             WHERE e.anime_id = :a AND e.absolute_number = :n
            """)
        .param("a", animeId)
        .param("n", absoluteNumber)
        .query()
        .singleRow();
  }

  private static List<Integer> range(int from, int to) {
    return java.util.stream.IntStream.rangeClosed(from, to).boxed().toList();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
