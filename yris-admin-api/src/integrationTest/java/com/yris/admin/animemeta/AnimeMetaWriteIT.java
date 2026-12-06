package com.yris.admin.animemeta;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.willThrow;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.animemeta.dto.interdomain.command.ConfirmSourceMappingCommand;
import com.yris.admin.animemeta.dto.interdomain.command.CorrectAnimeTitleCommand;
import com.yris.admin.animemeta.dto.interdomain.command.CorrectEpisodeTitleCommand;
import com.yris.admin.animemeta.dto.interdomain.result.EpisodeApplyResult;
import com.yris.admin.animemeta.exception.AnimeMetaException;
import com.yris.admin.animemeta.service.AnimeMetaService;
import com.yris.admin.animemeta.service.EpisodeTitleWriter;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 쓰기 4종을 <strong>실제 계약 함수와 서빙 축 위에서</strong> 돌린다.
 *
 * <p>두 저장소에 걸친 쓰기라 순서와 잔해가 이 슬라이스의 실질이다. 계약이 실제로 무엇을 저장하는지(수기 유래 표지)와, 뒤 단계가 실패했을 때 무엇이 남는지는 실물
 * 위에서만 확인된다 — 목으로 세우면 「불렀다」만 남고 「무엇이 남았다」가 사라진다.
 *
 * <p>스파이를 쓰는 자리는 <strong>서빙 쓰기 실패</strong> 하나뿐이다. 그 실패는 실물로 일으킬 수단이 없고, 계약의 검증 거부는 실제 계약이 내주므로 목이
 * 필요 없다.
 */
@PostgresSpringBootTest
class AnimeMetaWriteIT {

  private static final String ACTOR = "admin-example";

  @Autowired private AnimeMetaService animeMetaService;

  @MockitoSpyBean private EpisodeTitleWriter episodeTitleWriter;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearBothDatabases() {
    AnimeMetaFixtures.clear(guideGen());
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Nested
  @DisplayName("작품 제목 교정")
  class AnimeTitle {

    @Test
    @DisplayName("계약에 수기 유래로 남고 서빙 제목도 그 값이 된다")
    void writesToBothSurfaces() {
      long animeId = registeredAnime();
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), animeId, "옛 제목", null, null, null);

      animeMetaService.correctAnimeTitle(new CorrectAnimeTitleCommand(animeId, "별빛 수집가", ACTOR));

      assertThat(contractAnimeTitleKo(animeId)).isEqualTo("별빛 수집가");
      assertThat(contractAnimeTitleKoProvenance(animeId)).isEqualTo(AnimeMetaFixtures.MANUAL);
      assertThat(servingAnimeTitleKo(animeId)).isEqualTo("별빛 수집가");
    }

    /** 계약을 부르기 전에 거른다 — 부르고 나서 거절당하면 화면이 사유를 계약 거부로 읽는다. */
    @Test
    @DisplayName("공백만 든 값은 계약을 부르기 전에 거절한다")
    void rejectsBlankValueBeforeCallingContract() {
      long animeId = registeredAnime();

      assertThatThrownBy(
              () ->
                  animeMetaService.correctAnimeTitle(
                      new CorrectAnimeTitleCommand(animeId, "   ", ACTOR)))
          .isInstanceOf(AnimeMetaException.class)
          .extracting(exception -> ((AnimeMetaException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);

      assertThat(contractAnimeRowCount(animeId)).as("계약이 불렸다면 행이 만들어졌을 것이다").isZero();
    }

    /**
     * 수행자 이름이 계약 함수의 행위자 인자로 실제로 넘어가는가.
     *
     * <p>계약은 그 이름을 저장하지 않고 <strong>검증만</strong> 한다(작품 메타 표에 행위자 열이 없다). 그래서 「넘어갔다」를 확인할 수 있는 자리는 빈
     * 이름이 거절되는가 하나다 — 넘기지 않았다면 계약이 그 거절을 낼 수 없다. 세션에서 꺼내 싣는다는 사실 자체는 컨트롤러 슬라이스가 본다.
     */
    @Test
    @DisplayName("행위자 이름이 비면 계약이 거부한다")
    void contractRejectsBlankActor() {
      long animeId = registeredAnime();

      assertThatThrownBy(
              () ->
                  animeMetaService.correctAnimeTitle(
                      new CorrectAnimeTitleCommand(animeId, "별빛 수집가", "  ")))
          .isInstanceOf(AnimeMetaException.class)
          .extracting(exception -> ((AnimeMetaException) exception).getErrorCode())
          .isEqualTo(ErrorCode.CONTRACT_REJECTED);
    }
  }

  @Nested
  @DisplayName("회차 제목 교정")
  class EpisodeTitle {

    @Test
    @DisplayName("계약과 서빙 양쪽에 반영된다")
    void writesToBothSurfaces() {
      long animeId = registeredAnime();
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      AnimeMetaFixtures.insertEpisodeAxis(guideGen(), animeId, 3);
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 3, 3, "옛 제목");

      animeMetaService.correctEpisodeTitle(
          new CorrectEpisodeTitleCommand(animeId, 3, "ko", "역광의 해석", ACTOR));

      assertThat(contractEpisodeTitle(animeId, 3, "ko")).isEqualTo("역광의 해석");
      assertThat(contractEpisodeProvenance(animeId, 3, "ko")).isEqualTo(AnimeMetaFixtures.MANUAL);
      assertThat(servingEpisodeTitle(animeId, 3, "ko")).isEqualTo("역광의 해석");
    }

    /** EN·KO가 각각 독립으로 저장되므로 한 칸을 고쳐도 다른 칸이 흔들리지 않는다. */
    @Test
    @DisplayName("영어 칸만 고치면 한국어 칸은 그대로다")
    void keepsTheOtherLanguageUntouched() {
      long animeId = registeredAnime();
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      AnimeMetaFixtures.insertEpisodeAxis(guideGen(), animeId, 5);
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 5, "Old English", "지켜야 할 한국어");
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 5, 5, "지켜야 할 한국어");

      animeMetaService.correctEpisodeTitle(
          new CorrectEpisodeTitleCommand(animeId, 5, "en", "Backlight Reading", ACTOR));

      assertThat(contractEpisodeTitle(animeId, 5, "en")).isEqualTo("Backlight Reading");
      assertThat(contractEpisodeTitle(animeId, 5, "ko")).isEqualTo("지켜야 할 한국어");
      assertThat(servingEpisodeTitle(animeId, 5, "en")).isEqualTo("Backlight Reading");
      assertThat(servingEpisodeTitle(animeId, 5, "ko")).isEqualTo("지켜야 할 한국어");
    }

    /** 두 쓰기가 한 경계에 들지 않으면 아무도 안 가리키는 번역 행이 남는다(D-44). */
    @Test
    @DisplayName("포인터가 비어 있으면 번역 행을 만들어 붙이고 고아를 남기지 않는다")
    void mintsTranslationRowAndAttachesItInOneTransaction() {
      long animeId = registeredAnime();
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      AnimeMetaFixtures.insertEpisodeAxis(guideGen(), animeId, 7);
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 7, 7, null);

      animeMetaService.correctEpisodeTitle(
          new CorrectEpisodeTitleCommand(animeId, 7, "ko", "새로 붙인 제목", ACTOR));

      assertThat(servingEpisodeTitle(animeId, 7, "ko")).isEqualTo("새로 붙인 제목");
      assertThat(orphanTranslationCount()).as("고아 번역 행이 남으면 경계가 갈린 것이다").isZero();
    }

    /** 축의 정본은 계약이다 — 서버가 같은 판정을 두 벌로 들면 두 규칙이 갈린다. */
    @Test
    @DisplayName("회차 축에 없는 회차 교정은 계약이 거부한다")
    void contractRejectsEpisodeOutsideAxis() {
      long animeId = registeredAnime();

      assertThatThrownBy(
              () ->
                  animeMetaService.correctEpisodeTitle(
                      new CorrectEpisodeTitleCommand(animeId, 99, "ko", "축 밖 회차", ACTOR)))
          .isInstanceOf(AnimeMetaException.class)
          .extracting(exception -> ((AnimeMetaException) exception).getErrorCode())
          .isEqualTo(ErrorCode.CONTRACT_REJECTED);
    }

    /** 게시 전에는 반영 시점만 미뤄질 뿐 어드민이 잃는 것이 없다 — 메타 게시가 그 값을 함께 싣는다. */
    @Test
    @DisplayName("서빙 회차 행이 없으면 계약 쪽만 반영하고 성공한다")
    void succeedsWithContractOnlyBeforeMetadataPublish() {
      long animeId = registeredAnime();
      AnimeMetaFixtures.insertEpisodeAxis(guideGen(), animeId, 2);

      animeMetaService.correctEpisodeTitle(
          new CorrectEpisodeTitleCommand(animeId, 2, "ko", "게시 전 교정", ACTOR));

      assertThat(contractEpisodeTitle(animeId, 2, "ko")).isEqualTo("게시 전 교정");
    }

    /**
     * 뒤 단계가 실패해도 앞 단계를 되돌리지 않는다.
     *
     * <p>되돌리면 수기 표지까지 사라져 다음 재수집이 옛 값을 다시 실어 온다. 남긴 채로 사실을 알리면 다음 조회에서 그 행이 「값이 갈림」으로 보이고, 같은 값을 다시
     * 저장하는 것이 복구 경로다.
     */
    @Test
    @DisplayName("서빙 쓰기가 실패하면 파이프라인 반영 사실을 실어 503으로 답한다")
    void reportsHalfWrittenStateWhenServingFails() {
      long animeId = registeredAnime();
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      AnimeMetaFixtures.insertEpisodeAxis(guideGen(), animeId, 3);
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 3, 3, "옛 제목");
      willThrow(new DataAccessResourceFailureException("serving down"))
          .given(episodeTitleWriter)
          .writeEpisodeTitle(anyLong(), anyInt(), any(), any());

      assertThatThrownBy(
              () ->
                  animeMetaService.correctEpisodeTitle(
                      new CorrectEpisodeTitleCommand(animeId, 3, "ko", "역광의 해석", ACTOR)))
          .isInstanceOf(AnimeMetaException.class)
          .satisfies(
              exception -> {
                AnimeMetaException failure = (AnimeMetaException) exception;
                assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
                assertThat(failure.getMessage()).contains("pipeline already applied");
              });

      assertThat(contractEpisodeTitle(animeId, 3, "ko"))
          .as("앞 단계는 되돌리지 않는다 — 그 잔해가 「값이 갈림」으로 보인다")
          .isEqualTo("역광의 해석");
      assertThat(servingEpisodeTitle(animeId, 3, "ko")).isEqualTo("옛 제목");
    }
  }

  @Nested
  @DisplayName("수집분 반영")
  class Apply {

    @Test
    @DisplayName("미반영 4건이 반영되고 잔량이 0이 된다")
    void appliesEveryPendingEpisode() {
      long animeId = registeredAnime();
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      for (int ordinal = 1; ordinal <= 4; ordinal++) {
        AnimeMetaFixtures.insertEpisodeMeta(
            guideGen(), animeId, ordinal, null, "수집된 제목 " + ordinal);
        BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, ordinal, ordinal, null);
      }

      EpisodeApplyResult result = animeMetaService.apply(animeId);

      assertThat(result.results())
          .hasSize(4)
          .allSatisfy(row -> assertThat(row.outcome()).isEqualTo(AnimeMetaService.OUTCOME_APPLIED));
      assertThat(servingEpisodeTitle(animeId, 2, "ko")).isEqualTo("수집된 제목 2");
      assertThat(animeMetaService.summary(animeId).pending().notApplied()).isZero();
    }

    /** 한 행이 막혀도 나머지는 반영된다 — 행마다 트랜잭션이 따로 닫힌다. */
    @Test
    @DisplayName("서빙 회차 행이 없는 회차만 사유와 함께 건너뛴다")
    void skipsOnlyEpisodesWithoutServingRow() {
      long animeId = registeredAnime();
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      for (int ordinal = 1; ordinal <= 3; ordinal++) {
        AnimeMetaFixtures.insertEpisodeMeta(
            guideGen(), animeId, ordinal, null, "수집된 제목 " + ordinal);
        BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, ordinal, ordinal, null);
      }
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 4, null, "서빙에 자리가 없는 제목");

      EpisodeApplyResult result = animeMetaService.apply(animeId);

      assertThat(result.results())
          .filteredOn(row -> AnimeMetaService.OUTCOME_APPLIED.equals(row.outcome()))
          .hasSize(3);
      assertThat(result.results())
          .filteredOn(row -> row.episodeOrdinal() == 4)
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row.outcome()).isEqualTo(AnimeMetaService.OUTCOME_SKIPPED);
                assertThat(row.reason()).isEqualTo(AnimeMetaService.STATE_EPISODE_ABSENT);
              });
    }

    /** 화면이 실행 수단을 내지 않으므로 이 거절은 화면 우회와 조회 뒤 상태 변화를 막는 자리다. */
    @Test
    @DisplayName("서빙 회차 행이 하나도 없으면 게시 선행을 이유로 거절한다")
    void rejectsBeforeMetadataPublish() {
      long animeId = registeredAnime();
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 1, null, "수집된 제목");

      assertThatThrownBy(() -> animeMetaService.apply(animeId))
          .isInstanceOf(AnimeMetaException.class)
          .extracting(exception -> ((AnimeMetaException) exception).getErrorCode())
          .isEqualTo(ErrorCode.METADATA_NOT_PUBLISHED);
    }
  }

  @Nested
  @DisplayName("소스 매핑 확정")
  class Confirm {

    @Test
    @DisplayName("대상 키 세 값과 교정값 한 값으로 명령이 적재된다")
    void enqueuesCommandWithTargetKeyAndCorrection() {
      long animeId = registeredAnime();
      AnimeMetaFixtures.insertUnmappedSource(
          guideGen(), animeId, "s1e4", "tmdb_mapping_unresolved");

      animeMetaService.confirmSourceMapping(
          new ConfirmSourceMappingCommand(
              animeId, AnimeMetaFixtures.SOURCE_TMDB, "s1e4", 4, ACTOR));

      assertThat(commandCount(animeId, "source_mapping_correct")).isEqualTo(1);
      assertThat(commandTargetKeyValue(animeId, "source")).isEqualTo("tmdb");
      assertThat(commandTargetKeyValue(animeId, "source_key")).isEqualTo("s1e4");
      assertThat(commandTargetKeyValue(animeId, "anime_id")).isEqualTo(String.valueOf(animeId));
      assertThat(commandCorrectionValue(animeId, "ordinal")).isEqualTo("4");
    }

    @Test
    @DisplayName("목록에 없는 소스 항목의 확정은 거절한다")
    void rejectsUnknownSourceKey() {
      long animeId = registeredAnime();

      assertThatThrownBy(
              () ->
                  animeMetaService.confirmSourceMapping(
                      new ConfirmSourceMappingCommand(
                          animeId, AnimeMetaFixtures.SOURCE_TMDB, "s9e9", 9, ACTOR)))
          .isInstanceOf(AnimeMetaException.class)
          .extracting(exception -> ((AnimeMetaException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);

      assertThat(commandCount(animeId, "source_mapping_correct")).isZero();
    }
  }

  private long registeredAnime() {
    return BlockLayoutFixtures.insertAnime(core());
  }

  private String contractAnimeTitleKo(long animeId) {
    return guideGen()
        .sql("SELECT title_ko FROM anime_meta WHERE anime_id = :animeId")
        .param("animeId", animeId)
        .query(String.class)
        .single();
  }

  private String contractAnimeTitleKoProvenance(long animeId) {
    return guideGen()
        .sql("SELECT title_ko_provenance FROM anime_meta WHERE anime_id = :animeId")
        .param("animeId", animeId)
        .query(String.class)
        .single();
  }

  private long contractAnimeRowCount(long animeId) {
    return guideGen()
        .sql("SELECT count(*) FROM anime_meta WHERE anime_id = :animeId")
        .param("animeId", animeId)
        .query(Long.class)
        .single();
  }

  private String contractEpisodeTitle(long animeId, int ordinal, String language) {
    return guideGen()
        .sql(
            "SELECT episode_title_%s FROM anime_meta_episode".formatted(language)
                + " WHERE anime_id = :animeId AND episode_ordinal = :ordinal")
        .param("animeId", animeId)
        .param("ordinal", ordinal)
        .query(String.class)
        .single();
  }

  private String contractEpisodeProvenance(long animeId, int ordinal, String language) {
    return guideGen()
        .sql(
            "SELECT episode_title_%s_provenance FROM anime_meta_episode".formatted(language)
                + " WHERE anime_id = :animeId AND episode_ordinal = :ordinal")
        .param("animeId", animeId)
        .param("ordinal", ordinal)
        .query(String.class)
        .single();
  }

  private String servingAnimeTitleKo(long animeId) {
    return core()
        .sql(
            """
            SELECT t.ko_text FROM anime a
              JOIN translation t ON t.id = a.title_translation_id
             WHERE a.id = :animeId
            """)
        .param("animeId", animeId)
        .query(String.class)
        .single();
  }

  private String servingEpisodeTitle(long animeId, int absoluteNumber, String language) {
    return core()
        .sql(
            """
            SELECT t.%s_text FROM episode e
              JOIN translation t ON t.id = e.title_translation_id
             WHERE e.anime_id = :animeId AND e.absolute_number = :absoluteNumber
            """
                .formatted(language))
        .param("animeId", animeId)
        .param("absoluteNumber", absoluteNumber)
        .query(String.class)
        .single();
  }

  /** 소유 레포가 감사 뷰로 세워 둔 고아 판정을 그대로 쓴다 — 판정을 테스트가 다시 발명하지 않는다. */
  private long orphanTranslationCount() {
    return core().sql("SELECT count(*) FROM translation_orphan").query(Long.class).single();
  }

  private long commandCount(long animeId, String commandType) {
    return guideGen()
        .sql(
            """
            SELECT count(*) FROM review_command
             WHERE anime_id = :animeId AND command_type = :commandType
            """)
        .param("animeId", animeId)
        .param("commandType", commandType)
        .query(Long.class)
        .single();
  }

  private String commandTargetKeyValue(long animeId, String key) {
    return guideGen()
        .sql("SELECT target_key ->> :key FROM review_command WHERE anime_id = :animeId")
        .param("animeId", animeId)
        .param("key", key)
        .query(String.class)
        .single();
  }

  private String commandCorrectionValue(long animeId, String key) {
    return guideGen()
        .sql("SELECT correction ->> :key FROM review_command WHERE anime_id = :animeId")
        .param("animeId", animeId)
        .param("key", key)
        .query(String.class)
        .single();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
