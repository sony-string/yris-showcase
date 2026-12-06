package com.yris.cowatch.common.stub;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.EpisodeLink;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 예시 작품 둘(A1·A2)만 지원하는 작품 조회 — {@code stub} 프로파일의 작품 조회다(계약 9-1). 다른 프로파일은 실제 구현({@code
 * catalog.service.CowatchCatalogService}) 하나다.
 *
 * <p>A1은 두 언어 작품명·목록용·배너용 포스터 키가 있고 12화가 모두 우리 회차에 이어져 있다(넷플릭스 링크 전부 OK, 러닝타임 1,560초). 12화 모두 TVING
 * 링크도 있다(1,446초, 1화만 오프닝 0~11초 — SPEC-FDH-409-cowatch-api §3.10). 12화 모두 쿠팡플레이 링크도 있다(1,440초, 구간 없음
 * — yris-cowatch-extension#66). A2는 한국어 작품명만 있고 포스터 둘·우리 작품 연결이 없으며, 넷플릭스만 있고 2화는 링크가 없고 3화는 러닝타임이
 * 없다.
 *
 * <p>{@code stub} 기동 시드({@code catalog.service.CatalogStubSeeder})가 이 값을 작품 표 행으로 옮겨 목록·검색이 상세와 같은
 * 값을 낸다. 기본 프로파일로 띄우는 방·로비 테스트가 이 가짜를 쓰려면 testFixtures의 {@code FixedCatalogTestConfiguration}을
 * 가져온다.
 */
@Component
@Profile("stub")
public class FixedCatalogClient implements CatalogClient {

  static final int A1_RUNTIME_SEC = 1560;

  /** A1 회차가 이어진 우리 회차 ID 5127~5138 — 계약 예시 데이터 값이다. */
  static final long A1_OUR_EPISODE_BASE = 5126;

  private static final Map<Long, SupportedTitle> TITLES =
      Map.of(StubFixtures.A1, a1(), StubFixtures.A2, a2());

  @Override
  public Optional<SupportedTitle> findSupportedTitle(long cowatchTitleId) {
    return Optional.ofNullable(TITLES.get(cowatchTitleId));
  }

  /** A1 회차 하나의 넷플릭스 영상 ID — 동기화 상태 예시가 같은 값을 쓴다. */
  static String a1NetflixVideoId(int episodeNumber) {
    return "8100%04d".formatted(StubFixtures.A1_SEASON * 100 + episodeNumber);
  }

  private static SupportedTitle a1() {
    List<Episode> episodes = new ArrayList<>();
    for (int number = 1; number <= StubFixtures.A1_EPISODES.size(); number++) {
      String videoId = a1NetflixVideoId(number);
      EpisodeLink netflix = EpisodeLink.of(OttProvider.NETFLIX, videoId, A1_RUNTIME_SEC);
      String tvingVideoId = StubFixtures.a1TvingVideoId(number);
      EpisodeLink tving =
          new EpisodeLink(
              OttProvider.TVING,
              tvingVideoId,
              OttProvider.TVING.watchUrl(tvingVideoId),
              StubFixtures.A1_TVING_RUNTIME_SEC,
              number == 1 ? StubFixtures.A1_TVING_FIRST_OPENING : null,
              null);
      EpisodeLink coupangPlay =
          EpisodeLink.of(
              OttProvider.COUPANG_PLAY,
              StubFixtures.a1CoupangPlayVideoId(number),
              StubFixtures.A1_COUPANG_PLAY_RUNTIME_SEC);
      episodes.add(
          new Episode(
              StubFixtures.A1_EPISODES.get(number - 1),
              A1_OUR_EPISODE_BASE + number,
              number,
              videoId,
              netflix.url(),
              "OK",
              A1_RUNTIME_SEC,
              List.of(netflix, tving, coupangPlay)));
    }
    return new SupportedTitle(
        StubFixtures.A1,
        StubFixtures.A1_ANIME_ID,
        new AnimeTitle("진격의 거인", "Attack on Titan"),
        StubFixtures.A1_COVER_KEY,
        StubFixtures.A1_BANNER_KEY,
        List.of(new Season(StubFixtures.A1_SEASON, episodes)));
  }

  private static SupportedTitle a2() {
    List<Long> ids = StubFixtures.A2_EPISODES;
    return new SupportedTitle(
        StubFixtures.A2,
        null,
        new AnimeTitle("예시 작품", null),
        null,
        null,
        List.of(
            new Season(
                StubFixtures.A2_SEASON,
                List.of(
                    new Episode(
                        ids.get(0),
                        null,
                        1,
                        "82000101",
                        "https://www.netflix.com/watch/82000101",
                        "OK",
                        1440),
                    new Episode(ids.get(1), null, 2, null, null, "MISSING", 1440),
                    new Episode(
                        ids.get(2),
                        null,
                        3,
                        "82000103",
                        "https://www.netflix.com/watch/82000103",
                        "OK",
                        null)))));
  }
}
