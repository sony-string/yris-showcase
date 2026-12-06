package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.asset.AssetProperties;
import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.stub.FixedCatalogClient;
import com.yris.cowatch.room.repository.RoomSummary;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 작품 조회 결과로 회차 번호·작품 칸을 채우는 규칙 — 대체 작품 목록(A1·A2) 위에서 본다. */
class TitleEpisodesTest {

  private static final FixedCatalogClient CATALOG = new FixedCatalogClient();
  private static final SupportedTitle A1 = CATALOG.findSupportedTitle(17).orElseThrow();
  private static final SupportedTitle A2 = CATALOG.findSupportedTitle(23).orElseThrow();
  private static final AssetUrlFactory ASSETS =
      new AssetUrlFactory(new AssetProperties("https://asset.test"));

  @Test
  @DisplayName("회차의 (시즌, 화)를 찾고, 그 작품의 회차가 아니면 빈 값이다")
  void locatesEpisode() {
    assertThat(TitleEpisodes.locate(A1, 4131)).contains(new TitleEpisodes.Position(2, 5));
    assertThat(TitleEpisodes.locate(A1, 2301)).isEmpty();
  }

  @Test
  @DisplayName("위치는 시즌이 먼저고 같은 시즌이면 화 순서다")
  void ordersPositions() {
    assertThat(new TitleEpisodes.Position(2, 12)).isLessThan(new TitleEpisodes.Position(3, 1));
    assertThat(new TitleEpisodes.Position(2, 1)).isLessThan(new TitleEpisodes.Position(2, 2));
  }

  @Test
  @DisplayName("작품이 있으면 범위에 번호를 채우고, 빠졌으면 같이보기 ID만 남긴다")
  void fillsRange() {
    assertThat(TitleEpisodes.range(Optional.of(A1), 4127, 4138))
        .isEqualTo(new EpisodeRange(new EpisodeRef(4127, 2, 1), new EpisodeRef(4138, 2, 12)));
    assertThat(TitleEpisodes.range(Optional.empty(), 4127, 4138))
        .isEqualTo(
            new EpisodeRange(new EpisodeRef(4127, null, null), new EpisodeRef(4138, null, null)));
  }

  @Test
  @DisplayName("스냅샷 작품은 포스터 둘을 CDN 절대 주소로, 포스터 없는 작품은 null로 싣는다")
  void buildsSnapshotAnime() {
    assertThat(TitleEpisodes.snapshotAnime(17, Optional.of(A1), ASSETS))
        .isEqualTo(
            new RoomAnime(
                17,
                9L,
                new AnimeTitle("진격의 거인", "Attack on Titan"),
                "https://asset.test/cowatch/titles/17/cover.jpg",
                "https://asset.test/cowatch/titles/17/banner.jpg"));
    RoomAnime a2 = TitleEpisodes.snapshotAnime(23, Optional.of(A2), ASSETS);
    assertThat(a2.coverAssetUrl()).isNull();
    assertThat(a2.bannerAssetUrl()).isNull();
  }

  @Test
  @DisplayName("배너가 없는 작품은 배너 자리에 목록용 포스터 주소를 싣는다")
  void fallsBackToCoverForBanner() {
    SupportedTitle coverOnly =
        new SupportedTitle(
            31,
            null,
            new AnimeTitle("목록용만", null),
            "cowatch-cover/31/cover.aa.img",
            null,
            A2.seasons());

    RoomAnime anime = TitleEpisodes.snapshotAnime(31, Optional.of(coverOnly), ASSETS);

    assertThat(anime.coverAssetUrl()).isEqualTo("https://asset.test/cowatch-cover/31/cover.aa.img");
    assertThat(anime.bannerAssetUrl()).isEqualTo(anime.coverAssetUrl());
  }

  @Test
  @DisplayName("배너 주소는 배너 키, 없으면 목록용 키로 만들고 둘 다 없으면 null이다")
  void buildsBannerUrl() {
    assertThat(TitleEpisodes.bannerAssetUrl(ASSETS, "b.img", "c.img"))
        .isEqualTo("https://asset.test/b.img");
    assertThat(TitleEpisodes.bannerAssetUrl(ASSETS, null, "c.img"))
        .isEqualTo("https://asset.test/c.img");
    assertThat(TitleEpisodes.bannerAssetUrl(ASSETS, "b.img", null))
        .isEqualTo("https://asset.test/b.img");
    assertThat(TitleEpisodes.bannerAssetUrl(ASSETS, null, null)).isNull();
  }

  @Test
  @DisplayName("요약 작품은 포스터 키 둘을 그대로 둔다")
  void buildsSummaryAnime() {
    assertThat(TitleEpisodes.summaryAnime(17, Optional.of(A1)))
        .isEqualTo(
            new RoomSummary.Anime(
                17,
                9L,
                new AnimeTitle("진격의 거인", "Attack on Titan"),
                "cowatch/titles/17/cover.jpg",
                "cowatch/titles/17/banner.jpg"));
  }

  @Test
  @DisplayName("요약 작품은 배너가 없어도 목록용 키로 채우지 않고 null로 둔다")
  void keepsMissingBannerInSummary() {
    SupportedTitle coverOnly =
        new SupportedTitle(
            31,
            null,
            new AnimeTitle("목록용만", null),
            "cowatch-cover/31/cover.aa.img",
            null,
            A2.seasons());

    assertThat(TitleEpisodes.summaryAnime(31, Optional.of(coverOnly)).bannerAssetKey()).isNull();
  }

  @Test
  @DisplayName("지원 목록에서 빠진 작품은 같이보기 ID만 남기고 작품명 두 언어·이은 작품·포스터를 null로 둔다")
  void blanksRemovedTitle() {
    assertThat(TitleEpisodes.snapshotAnime(17, Optional.empty(), ASSETS))
        .isEqualTo(new RoomAnime(17, null, new AnimeTitle(null, null), null, null));
    assertThat(TitleEpisodes.summaryAnime(17, Optional.empty()))
        .isEqualTo(new RoomSummary.Anime(17, null, new AnimeTitle(null, null), null, null));
  }
}
