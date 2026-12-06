package com.yris.admin.animemeta;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.animemeta.dto.interdomain.command.ConfirmSourceMappingCommand;
import com.yris.admin.animemeta.dto.interdomain.result.AnimeMetaSummaryResult;
import com.yris.admin.animemeta.dto.interdomain.result.EpisodeMetaListResult;
import com.yris.admin.animemeta.dto.interdomain.result.SourceMappingListResult;
import com.yris.admin.animemeta.exception.AnimeMetaException;
import com.yris.admin.animemeta.service.AnimeMetaService;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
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
 * 조회 3종을 <strong>실제 두 표면 위에서</strong> 돌린다.
 *
 * <p>이 슬라이스의 값은 계약 뷰와 서빙 축을 맞춰 본 결과라 목으로는 아무것도 확인되지 않는다 — 반영 상태 판정도, 잔량 계수도 두 DB의 실제 행 위에서만 성립한다.
 * 계약 뷰가 raw 테이블 위에 서 있으므로 픽스처는 테스트 커넥션으로 그 테이블에 직접 넣는다(운영에서는 불가능한 경로다).
 *
 * <p>작품 식별자를 <strong>서빙 축이 발급한 값</strong>으로 쓰는 것은 두 DB가 그 번호로만 이어지기 때문이다(계약은 논리 참조라 외래키가 없다). 등록이
 * 먼저고 수집이 나중이라는 실제 순서와도 같다.
 */
@PostgresSpringBootTest
class AnimeMetaQueryIT {

  @Autowired private AnimeMetaService animeMetaService;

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
  @DisplayName("요약")
  class Summary {

    @Test
    @DisplayName("제목 4축이 실리고 한국어에만 수집 방식이 붙는다")
    void carriesFourTitleAxesWithProvenanceOnKoreanOnly() {
      long animeId = registeredAnime();
      GuideGenJobFixtures.insertAnimeMeta(
          guideGen(), animeId, "원피스", "ONE PIECE", "ONE PIECE", "ONE PIECE");

      AnimeMetaSummaryResult summary = animeMetaService.summary(animeId);

      assertThat(summary.titleKo().value()).isEqualTo("원피스");
      assertThat(summary.titleKo().provenance()).isEqualTo(AnimeMetaFixtures.COLLECTED);
      assertThat(summary.titleNative()).isEqualTo("ONE PIECE");
      assertThat(summary.titleRomaji()).isEqualTo("ONE PIECE");
      assertThat(summary.titleEnglish()).isEqualTo("ONE PIECE");
    }

    @Test
    @DisplayName("잔량 3종이 각각의 계수 규칙으로 실린다")
    void countsThreePendingSignals() {
      long animeId = registeredAnime();
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), animeId, "원피스", null, null, null);

      // KO 미확보 3건 — 수집 자체가 비어 있어 반영할 값이 없다(미반영 계수와 섞이지 않는다).
      for (int ordinal = 1; ordinal <= 3; ordinal++) {
        AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, ordinal, null, null);
        BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, ordinal, ordinal, null);
      }
      // 미반영 4건 — 수집값은 있고 서빙 값이 비어 있다.
      for (int ordinal = 4; ordinal <= 7; ordinal++) {
        AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, ordinal, null, "수집된 제목");
        BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, ordinal, ordinal, null);
      }
      AnimeMetaFixtures.insertUnmappedSource(
          guideGen(), animeId, "s1e8", "tmdb_mapping_unresolved");
      AnimeMetaFixtures.insertUnmappedSource(
          guideGen(), animeId, "s1e9", "tmdb_mapping_unresolved");

      AnimeMetaSummaryResult.Pending pending = animeMetaService.summary(animeId).pending();

      assertThat(pending.titleKoMissing()).isEqualTo(3);
      assertThat(pending.notApplied()).isEqualTo(4);
      assertThat(pending.sourceMappingUnresolved()).isEqualTo(2);
    }

    /** 계약은 작품 제목 미확보 사실을 회차 행에도 싣는다 — 그것까지 세면 잔량이 회차 수만큼 부푼다. */
    @Test
    @DisplayName("작품 한국어 제목 미확보는 회차 수만큼 부풀지 않는다")
    void doesNotInflateAnimeTitleMissingByEpisodeCount() {
      long animeId = registeredAnime();
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), animeId, null, "ONE PIECE", null, null);
      for (int ordinal = 1; ordinal <= 20; ordinal++) {
        AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, ordinal, "Episode", "회차 제목");
      }

      assertThat(animeMetaService.summary(animeId).pending().titleKoMissing())
          .as("작품 대표 행 한 건만 센다")
          .isEqualTo(1);
    }

    @Test
    @DisplayName("서빙 회차 행이 하나도 없으면 반영 실행을 열지 않는다")
    void closesApplyGateBeforeMetadataPublish() {
      long animeId = registeredAnime();
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), animeId, "원피스", null, null, null);

      assertThat(animeMetaService.summary(animeId).applyAvailable()).isFalse();

      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 1, 1, null);

      assertThat(animeMetaService.summary(animeId).applyAvailable()).isTrue();
    }

    /** 등록만 되고 잡을 안 돌린 작품이다 — 정상 상태이고, 그 위에서 한국어 제목 교정이 열려 있어야 한다. */
    @Test
    @DisplayName("계약 대표 행이 없어도 제목 4축을 비운 채 응답한다")
    void answersWithEmptyTitlesWhenNothingCollectedYet() {
      long animeId = registeredAnime();

      AnimeMetaSummaryResult summary = animeMetaService.summary(animeId);

      assertThat(summary.titleKo().value()).isNull();
      assertThat(summary.titleKo().provenance()).isNull();
      assertThat(summary.titleNative()).isNull();
      assertThat(summary.titleRomaji()).isNull();
      assertThat(summary.titleEnglish()).isNull();
      assertThat(summary.pending().titleKoMissing()).as("수집 전에도 한국어 제목은 미확보다").isEqualTo(1);
    }

    @Test
    @DisplayName("서빙 축에 없는 작품은 거절한다")
    void rejectsUnregisteredAnime() {
      assertThatThrownBy(() -> animeMetaService.summary(9999L))
          .isInstanceOf(AnimeMetaException.class)
          .extracting(exception -> ((AnimeMetaException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
    }
  }

  @Nested
  @DisplayName("회차 목록")
  class Episodes {

    @Test
    @DisplayName("수집값과 서빙 값이 각각 따로 실리고 다르면 값이 갈림이다")
    void carriesBothAxesAndMarksDivergence() {
      long animeId = registeredAnime();
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 3, "Morgania", "역광의 해석");
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 3, 3, "옛 제목");

      EpisodeMetaListResult.Episode episode = animeMetaService.episodes(animeId).items().getFirst();

      assertThat(episode.collectedKo().value()).isEqualTo("역광의 해석");
      assertThat(episode.servingKo()).isEqualTo("옛 제목");
      assertThat(episode.applyState()).isEqualTo(AnimeMetaService.STATE_DIVERGED);
    }

    @Test
    @DisplayName("반영 상태 5종이 각각의 조건으로 갈린다")
    void judgesFiveApplyStates() {
      long animeId = registeredAnime();
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);

      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 1, null, "같은 제목");
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 1, 1, "같은 제목");

      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 2, null, "수집된 제목");
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 2, 2, null);

      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 3, null, "새 제목");
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 3, 3, "옛 제목");

      // 4화는 서빙 회차 행 자체가 없다 — 다른 회차는 서 있으므로 게시 전 상태와 구분된다.
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 4, null, "수집된 제목");

      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 5, null, null);
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 5, 5, null);
      AnimeMetaFixtures.insertUnmappedSource(
          guideGen(), animeId, "s1e5", "tmdb_mapping_unresolved");

      assertThat(applyStates(animeId))
          .containsExactly(
              AnimeMetaService.STATE_APPLIED,
              AnimeMetaService.STATE_MISSING_IN_SERVING,
              AnimeMetaService.STATE_DIVERGED,
              AnimeMetaService.STATE_EPISODE_ABSENT,
              AnimeMetaService.STATE_SOURCE_MAPPING_UNRESOLVED);
    }

    /** 「회차가 없어 반영 불가」는 다른 상태보다 먼저 걸린다 — 반영으로 풀리지 않는 상태라 그것부터 말해야 한다. */
    @Test
    @DisplayName("서빙 회차 행이 없으면 미반영보다 회차 부재가 먼저 걸린다")
    void prefersEpisodeAbsentOverOtherStates() {
      long animeId = registeredAnime();
      long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
      BlockLayoutFixtures.insertEpisode(core(), animeId, seasonId, 1, 1, "1화");
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 1, null, "1화");
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 9, "Ninth", "9화 제목");

      assertThat(applyStates(animeId))
          .containsExactly(AnimeMetaService.STATE_APPLIED, AnimeMetaService.STATE_EPISODE_ABSENT);
    }

    @Test
    @DisplayName("회차 축이 비면 오류가 아니라 빈 목록이다")
    void answersWithEmptyListWhenNothingCollected() {
      long animeId = registeredAnime();

      EpisodeMetaListResult result = animeMetaService.episodes(animeId);

      assertThat(result.items()).isEmpty();
      assertThat(result.totalCount()).isZero();
      assertThat(result.pendingCount()).isZero();
    }

    /** 쪽 나누기 파라미터가 없다 — 전량을 내리고 쪽은 화면이 나눈다. */
    @Test
    @DisplayName("회차 1,000건도 전량으로 내린다")
    void carriesEveryEpisodeWithoutPaging() {
      long animeId = registeredAnime();
      guideGen()
          .sql(
              """
              INSERT INTO anime_meta_episode
                     (anime_id, episode_ordinal, episode_title_ko, episode_title_ko_provenance)
              SELECT :animeId, number, '회차 ' || number, 'collected'
                FROM generate_series(1, 1000) AS number
              """)
          .param("animeId", animeId)
          .update();

      EpisodeMetaListResult result = animeMetaService.episodes(animeId);

      assertThat(result.items()).hasSize(1000);
      assertThat(result.totalCount()).isEqualTo(1000);
      assertThat(result.pendingCount()).as("서빙에 아직 하나도 실리지 않았으므로 전량이 처리 대상이다").isEqualTo(1000);
    }

    @Test
    @DisplayName("통산 회차 오름차순으로 내린다")
    void ordersByEpisodeOrdinal() {
      long animeId = registeredAnime();
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 12, null, "12화");
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 2, null, "2화");
      AnimeMetaFixtures.insertEpisodeMeta(guideGen(), animeId, 7, null, "7화");

      assertThat(animeMetaService.episodes(animeId).items())
          .extracting(EpisodeMetaListResult.Episode::episodeOrdinal)
          .containsExactly(2, 7, 12);
    }

    private List<String> applyStates(long animeId) {
      return animeMetaService.episodes(animeId).items().stream()
          .map(EpisodeMetaListResult.Episode::applyState)
          .toList();
    }
  }

  @Nested
  @DisplayName("소스 매핑 목록")
  class SourceMappings {

    /** 이 표면은 대기 큐가 아니다 — 붙은 항목까지 실려야 「정상이라 볼 것이 없다」와 「아직 확인하지 않았다」가 갈린다. */
    @Test
    @DisplayName("붙은 것과 검수 필요를 함께 싣고 실패 갈래는 원문 그대로다")
    void carriesEveryRowWithRawMarker() {
      long animeId = registeredAnime();
      for (int index = 1; index <= 10; index++) {
        AnimeMetaFixtures.insertMappedSource(guideGen(), animeId, "s1e" + index, index);
      }
      AnimeMetaFixtures.insertUnmappedSource(
          guideGen(), animeId, "s1e11", "tmdb_mapping_air_date_ambiguous");
      AnimeMetaFixtures.insertUnmappedSource(
          guideGen(), animeId, "s1e12", "tmdb_mapping_ordinal_taken");

      SourceMappingListResult result = animeMetaService.sourceMappings(animeId);

      assertThat(result.totalCount()).isEqualTo(12);
      assertThat(result.items())
          .filteredOn(row -> "review_required".equals(row.mappingState()))
          .extracting(SourceMappingListResult.SourceMapping::marker)
          .containsExactlyInAnyOrder(
              "tmdb_mapping_air_date_ambiguous", "tmdb_mapping_ordinal_taken");
      assertThat(result.items())
          .filteredOn(row -> "auto_mapped".equals(row.mappingState()))
          .hasSize(10);
    }

    @Test
    @DisplayName("소스 항목 60건도 전량으로 내리고 소스·소스 키 순으로 정렬한다")
    void carriesEverySourceRowInOrder() {
      long animeId = registeredAnime();
      guideGen()
          .sql(
              """
              INSERT INTO episode_source_mapping
                     (anime_id, source_id, episode_ordinal, source_key, provenance)
              SELECT :animeId, 'tmdb', number, 's1e' || lpad(number::text, 3, '0'), 'auto'
                FROM generate_series(1, 58) AS number
              """)
          .param("animeId", animeId)
          .update();
      AnimeMetaFixtures.insertUnmappedSource(
          guideGen(), animeId, "s1e059", "tmdb_mapping_unresolved");
      AnimeMetaFixtures.insertSourceMapping(
          guideGen(), animeId, "anidb", "a1", null, "unknown_marker", null, null);

      SourceMappingListResult result = animeMetaService.sourceMappings(animeId);

      assertThat(result.totalCount()).isEqualTo(60);
      assertThat(result.items().getFirst().source()).as("소스 이름이 첫 정렬 키다").isEqualTo("anidb");
      assertThat(
              result.items().stream().skip(1).map(SourceMappingListResult.SourceMapping::sourceKey))
          .isSorted();
    }

    /** 계약이 갈래를 하나 늘려도 목록이 죽지 않아야 한다 — 닫힌 열거로 받지 않는 이유다. */
    @Test
    @DisplayName("계약에 없던 실패 갈래 코드도 행을 유지한 채 문자열 그대로 실린다")
    void toleratesUnknownMarker() {
      long animeId = registeredAnime();
      AnimeMetaFixtures.insertUnmappedSource(
          guideGen(), animeId, "s1e4", "tmdb_mapping_teleported");

      assertThat(animeMetaService.sourceMappings(animeId).items())
          .singleElement()
          .extracting(SourceMappingListResult.SourceMapping::marker)
          .isEqualTo("tmdb_mapping_teleported");
    }

    /** 대기 표시가 없으면 어드민이 같은 행을 다시 확정한다 — 그것을 막는 유일한 장치다. */
    @Test
    @DisplayName("확정 명령을 적재한 행에만 소화 대기와 지정 회차가 실린다")
    void marksOnlyRowsWithPendingCommand() {
      long animeId = registeredAnime();
      AnimeMetaFixtures.insertUnmappedSource(
          guideGen(), animeId, "s1e4", "tmdb_mapping_unresolved");
      AnimeMetaFixtures.insertUnmappedSource(
          guideGen(), animeId, "s1e5", "tmdb_mapping_unresolved");

      animeMetaService.confirmSourceMapping(
          new ConfirmSourceMappingCommand(
              animeId, AnimeMetaFixtures.SOURCE_TMDB, "s1e4", 4, "admin-example"));

      List<SourceMappingListResult.SourceMapping> items =
          animeMetaService.sourceMappings(animeId).items();

      assertThat(items)
          .filteredOn(SourceMappingListResult.SourceMapping::commandPending)
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row.sourceKey()).isEqualTo("s1e4");
                assertThat(row.pendingOrdinal()).isEqualTo(4);
              });
      assertThat(items)
          .filteredOn(row -> "s1e5".equals(row.sourceKey()))
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row.commandPending()).isFalse();
                assertThat(row.pendingOrdinal()).isNull();
              });
    }
  }

  /** 서빙 축에 작품 하나 — 두 DB를 잇는 식별자가 여기서 발급된다. */
  private long registeredAnime() {
    return BlockLayoutFixtures.insertAnime(core());
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
