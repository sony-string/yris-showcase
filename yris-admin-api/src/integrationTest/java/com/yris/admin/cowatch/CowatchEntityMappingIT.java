package com.yris.admin.cowatch;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.crossdb.cowatch.entity.CollectStage;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchNetflixTitle;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitle;
import com.yris.admin.crossdb.cowatch.entity.FoundBy;
import com.yris.admin.crossdb.cowatch.entity.LinkSource;
import com.yris.admin.crossdb.cowatch.entity.NumberSource;
import com.yris.admin.crossdb.cowatch.entity.RuntimeSource;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import com.yris.admin.crossdb.cowatch.repository.CowatchNetflixTitleRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 엔티티 셋이 형제 마이그레이션이 만든 표 위에서 실제로 왕복하는가(SPEC §4 케이스 3).
 *
 * <p>이 층의 실패는 부팅을 통과한다 — 열 이름·타입({@code BIGINT[]}·{@code DATE}·열거 문자열)이 어긋나도 첫 쓰기·읽기에서야 터진다. 쓰기는 이름
 * 있는 매니저({@code cowatchTransactionManager})를 탄다.
 */
class CowatchEntityMappingIT extends CowatchIntegrationTest {

  @Autowired private CowatchNetflixTitleRepository netflixTitleRepository;

  @Autowired
  @Qualifier("cowatchTransactionManager")
  private PlatformTransactionManager cowatchTransactionManager;

  @Test
  @DisplayName("케이스 3 — 세 엔티티의 모든 칸(그룹·번호 칸, TMDB 회차와 직접 추가 회차)이 그대로 돌아오고 created_at은 DB가 채운다")
  void roundTripsEveryColumn() {
    Instant at = Instant.parse("2026-09-28T09:00:00Z");
    TransactionTemplate tx = new TransactionTemplate(cowatchTransactionManager);

    long[] ids =
        tx.execute(
            status -> {
              CowatchTitle title =
                  CowatchTitle.collected(
                      TitleKind.TV, 209_867L, "장송의 프리렌", "Frieren", 2, at, "admin-example");
              title.linkAnime(3L);
              title.changeCover("cowatch-cover/1/cover.0123456789abcdef.img");
              title.changeBanner("cowatch-cover/1/banner.fedcba9876543210.img");
              title.publish(true);
              title.collectFailed(
                  CollectStage.NETFLIX, "netflix-changed", "stale query", at, "admin-example");
              title.changeEpisodeGroup("679231eba8ce3489ceb57efc", "Seasons");
              titleRepository.saveAndFlush(title);

              CowatchNetflixTitle netflix =
                  CowatchNetflixTitle.attached(title.getId(), 81_726_714L, FoundBy.MANUAL, 1, true);
              netflix.replaceLeftovers(List.of(81_700_039L, 81_700_040L));
              netflixTitleRepository.saveAndFlush(netflix);

              CowatchEpisode episode = CowatchEpisode.fromTmdb(title.getId(), 1, 30, 2, 2, 1, at);
              episode.changeNumber(2, 5);
              episode.refreshTmdb("1화", "Episode 1", LocalDate.of(2023, 9, 29), 26);
              episode.changeRuntime(1_700, RuntimeSource.MANUAL);
              episode.link(81_700_001L, netflix.getId(), LinkSource.MANUAL);
              episode.linkEpisode(4_103L);
              episode.markTmdbMissing(true);
              episodeRepository.saveAndFlush(episode);

              CowatchEpisode added =
                  CowatchEpisode.manuallyAdded(
                      title.getId(), 2, 11, 2, 1_500, "추가", null, LocalDate.of(2026, 4, 3), at);
              episodeRepository.saveAndFlush(added);
              return new long[] {title.getId(), netflix.getId(), episode.getId(), added.getId()};
            });

    tx.executeWithoutResult(
        status -> {
          CowatchTitle title = titleRepository.findById(ids[0]).orElseThrow();
          assertThat(title.getTmdbId()).isEqualTo(209_867L);
          assertThat(title.getTitleKo()).isEqualTo("장송의 프리렌");
          assertThat(title.getTitleEn()).isEqualTo("Frieren");
          assertThat(title.getAnimeId()).isEqualTo(3L);
          assertThat(title.getCoverAssetKey())
              .isEqualTo("cowatch-cover/1/cover.0123456789abcdef.img");
          assertThat(title.getBannerAssetKey())
              .isEqualTo("cowatch-cover/1/banner.fedcba9876543210.img");
          assertThat(title.isPublished()).isTrue();
          assertThat(title.getUpcomingSkipped()).isEqualTo(2);
          assertThat(title.getLastCollectedAt()).isEqualTo(at);
          assertThat(title.getLastCollectedBy()).isEqualTo("admin-example");
          assertThat(title.getLastErrorStage()).isEqualTo(CollectStage.NETFLIX);
          assertThat(title.getLastErrorCode()).isEqualTo("netflix-changed");
          assertThat(title.getLastErrorMessage()).isEqualTo("stale query");
          assertThat(title.getCreatedAt()).as("DB 기본값이 채운다").isNotNull();
          assertThat(title.getUpdatedAt()).isEqualTo(at);
          assertThat(title.getTmdbEpisodeGroupId()).isEqualTo("679231eba8ce3489ceb57efc");
          assertThat(title.getTmdbEpisodeGroupName()).isEqualTo("Seasons");

          CowatchNetflixTitle netflix = netflixTitleRepository.findById(ids[1]).orElseThrow();
          assertThat(netflix.getFoundBy()).isEqualTo(FoundBy.MANUAL);
          assertThat(netflix.getAttachOrder()).isEqualTo(1);
          assertThat(netflix.isTitleMismatch()).isTrue();
          assertThat(netflix.getLeftoverVideoIds()).containsExactly(81_700_039L, 81_700_040L);
          assertThat(netflix.getCreatedAt()).isNotNull();

          CowatchEpisode episode = episodeRepository.findById(ids[2]).orElseThrow();
          assertThat(episode.getAirDate()).isEqualTo(LocalDate.of(2023, 9, 29));
          assertThat(episode.getTmdbRuntimeMin()).isEqualTo(26);
          assertThat(episode.getRuntimeSec()).isEqualTo(1_700);
          assertThat(episode.getRuntimeSource()).isEqualTo(RuntimeSource.MANUAL);
          assertThat(episode.getNetflixVideoId()).isEqualTo(81_700_001L);
          assertThat(episode.getNetflixTitleRef()).isEqualTo(ids[1]);
          assertThat(episode.getLinkSource()).isEqualTo(LinkSource.MANUAL);
          assertThat(episode.getEpisodeId()).isEqualTo(4_103L);
          assertThat(episode.isTmdbMissing()).isTrue();
          assertThat(episode.getCreatedAt()).isNotNull();
          assertThat(List.of(episode.getSeasonNumber(), episode.getEpisodeNumber()))
              .containsExactly(2, 5);
          assertThat(List.of(episode.getTmdbSeasonNumber(), episode.getTmdbEpisodeNumber()))
              .containsExactly(1, 30);
          assertThat(List.of(episode.getAutoSeasonNumber(), episode.getAutoEpisodeNumber()))
              .containsExactly(2, 2);
          assertThat(episode.getNumberSource()).isEqualTo(NumberSource.MANUAL);

          CowatchEpisode added = episodeRepository.findById(ids[3]).orElseThrow();
          assertThat(added.isManuallyAdded()).isTrue();
          assertThat(added.getTmdbSeasonNumber()).isNull();
          assertThat(added.getAutoEpisodeNumber()).isNull();
          assertThat(added.getNumberSource()).isEqualTo(NumberSource.MANUAL);
          assertThat(added.getRuntimeSource()).isEqualTo(RuntimeSource.MANUAL);
          assertThat(added.getRuntimeSec()).isEqualTo(1_500);
          assertThat(added.getTitleKo()).isEqualTo("추가");
          assertThat(added.getAirDate()).isEqualTo(LocalDate.of(2026, 4, 3));
        });

    Map<String, Object> raw = fixtures.titleRow(ids[0]);
    assertThat(raw.get("last_error_stage")).as("열거는 대문자 문자열로 저장된다").isEqualTo("NETFLIX");
    assertThat(
            cowatchDb
                .sql("SELECT link_source FROM cowatch_episode WHERE id = :id")
                .param("id", ids[2])
                .query(String.class)
                .single())
        .isEqualTo("MANUAL");
  }
}
