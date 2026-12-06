package com.yris.admin.anime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.anime.dto.interdomain.command.SaveAnimeTitlesCommand;
import com.yris.admin.anime.dto.interdomain.result.AnimePresentationResult;
import com.yris.admin.anime.service.AnimePresentationService;
import com.yris.admin.animemeta.AnimeMetaFixtures;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 작품 제목 저장과 편집 화면 표시 정보를 <strong>실제 계약 함수와 운영 DB 위에서</strong> 돌린다(SPEC-FDH-135-anime-write).
 *
 * <p>두 저장소에 걸친 쓰기라 «무엇이 어디에 남았나»가 실질이다 — 한국어는 계약에 수기 유래로, 영어는 운영 DB에만 남아야 한다.
 */
@PostgresSpringBootTest
class AnimePresentationIT {

  private static final String ACTOR = "admin-example";

  @Autowired private AnimePresentationService service;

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

  @Test
  @DisplayName("두 언어 — 한국어는 계약에 수기로·운영 DB에, 영어는 운영 DB에만 남는다")
  void savesKoreanToBothAndEnglishToServingOnly() {
    long animeId = BlockLayoutFixtures.insertAnime(core());

    AnimePresentationResult saved =
        service.saveTitles(
            new SaveAnimeTitlesCommand(animeId, " 진격의 거인 ", "Attack on Titan", ACTOR));

    assertThat(saved.titleKo()).isEqualTo("진격의 거인");
    assertThat(saved.titleEn()).isEqualTo("Attack on Titan");
    assertThat(servingTitle(animeId, "ko_text")).isEqualTo("진격의 거인");
    assertThat(servingTitle(animeId, "en_text")).isEqualTo("Attack on Titan");
    assertThat(contractColumn(animeId, "title_ko")).isEqualTo("진격의 거인");
    assertThat(contractColumn(animeId, "title_ko_provenance")).isEqualTo(AnimeMetaFixtures.MANUAL);
    assertThat(contractColumn(animeId, "title_english")).as("영어는 파이프라인에 쓰지 않는다").isNull();
  }

  @Test
  @DisplayName("영어만 보내면 한국어는 그대로이고 계약 행이 생기지 않는다")
  void englishOnlyLeavesKoreanAndContractAlone() {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    String koreanBefore = servingTitle(animeId, "ko_text");

    service.saveTitles(new SaveAnimeTitlesCommand(animeId, null, "Attack on Titan", ACTOR));

    assertThat(servingTitle(animeId, "ko_text")).isEqualTo(koreanBefore);
    assertThat(servingTitle(animeId, "en_text")).isEqualTo("Attack on Titan");
    assertThat(contractRowCount(animeId)).isZero();
  }

  @Test
  @DisplayName("표시 정보 — 수집 영어와 운영 DB 영어가 다르면 갈림이다")
  void presentationFlagsDivergedEnglish() {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    GuideGenJobFixtures.insertAnimeMeta(
        guideGen(), animeId, "진격의 거인", null, "Shingeki no Kyojin", null);
    service.saveTitles(new SaveAnimeTitlesCommand(animeId, null, "Attack on Titan", ACTOR));

    AnimePresentationResult result = service.presentation(animeId);

    assertThat(result.collectedTitleEn()).isEqualTo("Shingeki no Kyojin");
    assertThat(result.titleEn()).isEqualTo("Attack on Titan");
    assertThat(result.titleEnDiverged()).isTrue();
  }

  /** 빈 칸은 {@code null}로 읽는다 — {@code single()}은 값이 없는 행을 실패로 본다. */
  private String servingTitle(long animeId, String column) {
    return core()
        .sql(
            "SELECT t."
                + column
                + " FROM anime a JOIN translation t ON t.id = a.title_translation_id"
                + " WHERE a.id = :animeId")
        .param("animeId", animeId)
        .query(String.class)
        .list()
        .getFirst();
  }

  private String contractColumn(long animeId, String column) {
    return guideGen()
        .sql("SELECT " + column + " FROM anime_meta WHERE anime_id = :animeId")
        .param("animeId", animeId)
        .query(String.class)
        .list()
        .getFirst();
  }

  private long contractRowCount(long animeId) {
    return guideGen()
        .sql("SELECT count(*) FROM anime_meta WHERE anime_id = :animeId")
        .param("animeId", animeId)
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
