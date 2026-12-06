package com.yris.cowatch.catalog.service;

import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository;
import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository.EpisodeLinkSeed;
import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository.EpisodeSeed;
import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository.OttTitleSeed;
import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository.TitleSeed;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.EpisodeLink;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.stub.FixedCatalogClient;
import com.yris.cowatch.common.stub.StubFixtures;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code stub}으로 뜰 때 가짜 작품 조회의 A1·A2를 작품 표 행으로 넣는다 — 없을 때만.
 *
 * <p>{@code stub}의 상세는 가짜({@link FixedCatalogClient})를 따르지만 목록·검색은 표를 읽는다. 시드가 없으면 목록이 비어 방 만들기 화면이
 * 가짜 작품을 고를 수 없다. 가짜의 값을 그대로 옮기므로 실제 구현이 이 행을 읽으면 가짜와 같은 결과가 나온다(계약 테스트가 그것을 본다).
 *
 * <p>계약에 없는 칸은 이렇게 채운다: 공개, TMDB·넷플릭스 작품 번호는 시드 전용 음수(작품 ID의 음수), 넷플릭스 작품은 작품마다 한 행(행 ID는 작품 ID),
 * 통산 번호는 (시즌, 화) 순 1부터, 링크가 있으면 출처 {@code AUTO}, 러닝타임이 있으면 출처 {@code TMDB}와 TMDB 분(초 ÷ 60 − 2), 방영일
 * 없음.
 *
 * <p>링크는 옛 넷플릭스 칸(회차 표·넷플릭스 작품 표)과 OTT 공용 표(V27) 두 곳에 쓴다 — 이번 릴리스 어드민과 같다(LD-2). 공용 표의 넷플릭스 작품 행
 * ID는 작품 ID, 외부 ID는 작품 ID의 음수 글자, 넷플릭스 링크 길이는 비운다(회차 길이를 쓴다, LD-1). TVING·쿠팡플레이 작품 행은 A1에만
 * 있다({@link StubFixtures#A1_TVING_TITLE_ROW}·{@link StubFixtures#A1_COUPANG_PLAY_TITLE_ROW}).
 */
@Service
@Profile("stub")
@Transactional
public class CatalogStubSeeder implements ApplicationRunner {

  /** 넷플릭스 재생 시간이 TMDB 러닝타임보다 대체로 2분 길다 — 시드의 TMDB 분을 거꾸로 만든다. */
  private static final int NETFLIX_EXTRA_MINUTES = 2;

  /** 가짜가 아는 작품 — 고정 ID의 정본은 {@link StubFixtures}다. */
  private static final List<Long> TITLE_IDS = List.of(StubFixtures.A1, StubFixtures.A2);

  private final FixedCatalogClient fixedCatalogClient;
  private final CatalogStubSeedRepository repository;

  public CatalogStubSeeder(
      FixedCatalogClient fixedCatalogClient, CatalogStubSeedRepository repository) {
    this.fixedCatalogClient = fixedCatalogClient;
    this.repository = repository;
  }

  @Override
  public void run(ApplicationArguments args) {
    seed();
  }

  /** A1·A2 행을 없을 때만 넣고 identity 시퀀스를 올린다. 여러 번 불러도 행 수가 그대로다. */
  public void seed() {
    for (long titleId : TITLE_IDS) {
      SupportedTitle title = fixedCatalogClient.findSupportedTitle(titleId).orElseThrow();
      repository.insertTitle(
          new TitleSeed(
              titleId,
              -titleId,
              title.title().ko(),
              title.title().en(),
              title.animeId(),
              title.coverAssetKey(),
              title.bannerAssetKey()));
      repository.insertNetflixTitle(titleId, titleId, -titleId);
      repository.insertOttTitle(
          new OttTitleSeed(
              titleId,
              titleId,
              OttProvider.NETFLIX.name(),
              Long.toString(-titleId),
              1,
              null,
              null));
      Set<OttProvider> attached = EnumSet.of(OttProvider.NETFLIX);
      int cumulative = 0;
      for (Season season : title.seasons()) {
        for (Episode episode : season.episodes()) {
          repository.insertEpisode(toSeed(titleId, season.number(), ++cumulative, episode));
          for (EpisodeLink link : episode.links()) {
            if (attached.add(link.provider())) {
              insertA1OttTitle(titleId, link.provider());
            }
            repository.insertEpisodeLink(toLinkSeed(titleId, episode, link));
          }
        }
      }
    }
    repository.raiseIdentitySequences();
  }

  /** 넷플릭스 밖 OTT 작품 행 — 가짜가 TVING·쿠팡플레이 링크를 둔 작품은 A1뿐이다. */
  private void insertA1OttTitle(long titleId, OttProvider provider) {
    if (titleId != StubFixtures.A1) {
      throw new IllegalStateException(provider + " 작품 행은 A1에만 정해 두었다: " + titleId);
    }
    repository.insertOttTitle(
        switch (provider) {
          case TVING ->
              new OttTitleSeed(
                  StubFixtures.A1_TVING_TITLE_ROW,
                  titleId,
                  OttProvider.TVING.name(),
                  StubFixtures.A1_TVING_PROGRAM,
                  2,
                  StubFixtures.A1_TVING_VERSION,
                  StubFixtures.A1_TVING_BUNDLE);
          case COUPANG_PLAY ->
              new OttTitleSeed(
                  StubFixtures.A1_COUPANG_PLAY_TITLE_ROW,
                  titleId,
                  OttProvider.COUPANG_PLAY.name(),
                  StubFixtures.A1_COUPANG_PLAY_TITLE,
                  3,
                  null,
                  null);
          case NETFLIX -> throw new IllegalStateException("넷플릭스 작품 행은 작품마다 먼저 넣는다");
        });
  }

  private static long a1OttTitleRow(OttProvider provider) {
    return switch (provider) {
      case TVING -> StubFixtures.A1_TVING_TITLE_ROW;
      case COUPANG_PLAY -> StubFixtures.A1_COUPANG_PLAY_TITLE_ROW;
      case NETFLIX -> throw new IllegalStateException("넷플릭스 링크의 출처는 작품 ID다");
    };
  }

  private static EpisodeLinkSeed toLinkSeed(long titleId, Episode episode, EpisodeLink link) {
    boolean netflix = link.provider() == OttProvider.NETFLIX;
    List<Integer> opening = link.openingSec();
    List<Integer> recap = link.recapSec();
    return new EpisodeLinkSeed(
        episode.cowatchEpisodeId(),
        link.provider().name(),
        link.videoId(),
        netflix ? titleId : a1OttTitleRow(link.provider()),
        netflix ? null : link.runtimeSec(),
        opening == null ? null : opening.get(0),
        opening == null ? null : opening.get(1),
        recap == null ? null : recap.get(0),
        recap == null ? null : recap.get(1));
  }

  private static EpisodeSeed toSeed(long titleId, int season, int cumulative, Episode episode) {
    boolean linked = episode.netflixVideoId() != null;
    Integer runtimeSec = episode.runtimeSec();
    return new EpisodeSeed(
        episode.cowatchEpisodeId(),
        titleId,
        season,
        episode.number(),
        cumulative,
        runtimeSec == null ? null : runtimeSec / 60 - NETFLIX_EXTRA_MINUTES,
        runtimeSec,
        runtimeSec == null ? null : "TMDB",
        linked ? Long.valueOf(episode.netflixVideoId()) : null,
        linked ? titleId : null,
        linked ? "AUTO" : null,
        episode.episodeId());
  }
}
