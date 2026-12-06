package com.yris.cowatch.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository;
import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository.EpisodeLinkSeed;
import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository.EpisodeSeed;
import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository.OttTitleSeed;
import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository.TitleSeed;
import com.yris.cowatch.common.stub.FixedCatalogClient;
import com.yris.cowatch.common.stub.StubFixtures;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * {@code stub} 시드가 가짜의 A1·A2를 {@code
 * yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md}의 stub 시드 표대로 행으로 바꾼다.
 */
class CatalogStubSeederTest {

  private final CatalogStubSeedRepository repository = mock(CatalogStubSeedRepository.class);
  private final CatalogStubSeeder seeder =
      new CatalogStubSeeder(new FixedCatalogClient(), repository);

  @Test
  @DisplayName("작품은 공개로, TMDB·넷플릭스 작품 번호는 작품 ID의 음수로, 포스터 키 둘은 가짜 값 그대로 넣는다")
  void seedsTitles() {
    seeder.seed();

    ArgumentCaptor<TitleSeed> titles = ArgumentCaptor.forClass(TitleSeed.class);
    verify(repository, times(2)).insertTitle(titles.capture());
    assertThat(titles.getAllValues())
        .extracting(TitleSeed::id, TitleSeed::tmdbId, TitleSeed::animeId)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(17L, -17L, 9L),
            org.assertj.core.groups.Tuple.tuple(23L, -23L, null));
    assertThat(titles.getAllValues())
        .extracting(TitleSeed::coverAssetKey, TitleSeed::bannerAssetKey)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                StubFixtures.A1_COVER_KEY, StubFixtures.A1_BANNER_KEY),
            org.assertj.core.groups.Tuple.tuple(null, null));
    verify(repository).insertNetflixTitle(17, 17, -17);
    verify(repository).insertNetflixTitle(23, 23, -23);
    verify(repository).raiseIdentitySequences();
  }

  @Test
  @DisplayName("회차는 통산 번호 1부터, 링크는 AUTO와 그 작품의 넷플릭스 행, 러닝타임은 TMDB와 초 ÷ 60 − 2분이다")
  void seedsEpisodes() {
    seeder.seed();

    ArgumentCaptor<EpisodeSeed> episodes = ArgumentCaptor.forClass(EpisodeSeed.class);
    verify(repository, times(15)).insertEpisode(episodes.capture());
    List<EpisodeSeed> seeds = episodes.getAllValues();

    assertThat(seeds.getFirst())
        .isEqualTo(
            new EpisodeSeed(4127, 17, 2, 1, 1, 24, 1_560, "TMDB", 81_000_201L, 17L, "AUTO", 5127L));
    assertThat(seeds.get(11).cumulativeNumber()).isEqualTo(12);
    assertThat(seeds.subList(12, 15))
        .containsExactly(
            new EpisodeSeed(2301, 23, 1, 1, 1, 22, 1_440, "TMDB", 82_000_101L, 23L, "AUTO", null),
            new EpisodeSeed(2302, 23, 1, 2, 2, 22, 1_440, "TMDB", null, null, null, null),
            new EpisodeSeed(2303, 23, 1, 3, 3, null, null, null, 82_000_103L, 23L, "AUTO", null));
  }

  @Test
  @DisplayName(
      "FDH-409·#66 — OTT 작품 행은 넷플릭스 17·23(ID = 작품 ID, 외부 ID = 작품 ID 음수)과 A1 TVING 1017(P001336142·SUB·"
          + "T100003269)·A1 쿠팡플레이 2017(주술회전 UUID, 판·묶음 없음)이고, 링크 행은 A1 넷플릭스 12·TVING 12(1,446초, 1화만"
          + " 오프닝 0~11)·쿠팡플레이 12(1,440초, 구간 없음)·A2 넷플릭스 2(2화 없음)다")
  void seedsOttTables() {
    seeder.seed();

    ArgumentCaptor<OttTitleSeed> titles = ArgumentCaptor.forClass(OttTitleSeed.class);
    verify(repository, times(4)).insertOttTitle(titles.capture());
    assertThat(titles.getAllValues())
        .containsExactlyInAnyOrder(
            new OttTitleSeed(17, 17, "NETFLIX", "-17", 1, null, null),
            new OttTitleSeed(1017, 17, "TVING", "P001336142", 2, "SUB", "T100003269"),
            new OttTitleSeed(
                2017, 17, "COUPANG_PLAY", "84b84af0-277f-4e7f-b936-11c5825c005d", 3, null, null),
            new OttTitleSeed(23, 23, "NETFLIX", "-23", 1, null, null));

    ArgumentCaptor<EpisodeLinkSeed> links = ArgumentCaptor.forClass(EpisodeLinkSeed.class);
    verify(repository, times(38)).insertEpisodeLink(links.capture());
    List<EpisodeLinkSeed> seeds = links.getAllValues();
    assertThat(seeds)
        .contains(
            new EpisodeLinkSeed(4127, "NETFLIX", "81000201", 17, null, null, null, null, null),
            new EpisodeLinkSeed(4127, "TVING", "E003278306", 1017, 1_446, 0, 11, null, null),
            new EpisodeLinkSeed(4138, "TVING", "E003278317", 1017, 1_446, null, null, null, null),
            new EpisodeLinkSeed(
                4127,
                "COUPANG_PLAY",
                "21d1ec6a-7c50-402e-acda-8bf722bf65af",
                2017,
                1_440,
                null,
                null,
                null,
                null),
            new EpisodeLinkSeed(
                4138,
                "COUPANG_PLAY",
                "c0c0a000-0000-4000-8000-000000000012",
                2017,
                1_440,
                null,
                null,
                null,
                null),
            new EpisodeLinkSeed(2301, "NETFLIX", "82000101", 23, null, null, null, null, null),
            new EpisodeLinkSeed(2303, "NETFLIX", "82000103", 23, null, null, null, null, null));
    assertThat(seeds).filteredOn(seed -> seed.provider().equals("TVING")).hasSize(12);
    assertThat(seeds).filteredOn(seed -> seed.provider().equals("COUPANG_PLAY")).hasSize(12);
    assertThat(seeds).noneMatch(seed -> seed.cowatchEpisodeId() == 2302);
  }
}
