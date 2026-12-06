package com.yris.cowatch.common.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 작품 조회 계약 테스트 — 가짜와 실제 구현이 같은 테스트를 통과한다.
 *
 * <p>기대값은 {@code yris-docs/context/cowatch/interface-contract.html}의 예시 데이터 절(A1·A2)이다. 가짜는 이 값을
 * 그대로 들고 있고, 실제 구현은 {@code stub} 기동 시드가 같은 값을 표 행으로 옮긴 DB를 읽는다. 표시 이름의 {@code #n}은 {@code
 * yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md} 케이스 표 번호다(57 가짜 · 58 실제).
 *
 * <p>계약에 값이 없는 넷플릭스 회차 ID는 숫자 문자열인지와 재생 주소가 그 ID로 만들어졌는지만 본다. 회차 {@code links}(FDH-409 케이스 26)는
 * {@code yris-docs/story/fdh-409-같이보기-tving-지원/fdh-410-tving-계약-db/spec.md} §3.10의 stub 값을 그대로 본다.
 */
public abstract class CatalogClientContractTest {

  private static final String WATCH_URL = "https://www.netflix.com/watch/";

  /** 검사할 구현. 시드가 필요하면 하위 클래스가 이 메서드를 부르기 전에 넣는다. */
  protected abstract CatalogClient catalogClient();

  @Test
  @DisplayName("#57·#58 — A1은 우리 작품 9에 이은 두 언어 작품, 목록용·배너용 포스터 키, TMDB 시즌 2의 1~12화다")
  void attackOnTitan() {
    SupportedTitle title = catalogClient().findSupportedTitle(17).orElseThrow();

    assertThat(title.cowatchTitleId()).isEqualTo(17);
    assertThat(title.animeId()).isEqualTo(9L);
    assertThat(title.title()).isEqualTo(new AnimeTitle("진격의 거인", "Attack on Titan"));
    assertThat(title.coverAssetKey()).isNotBlank();
    assertThat(title.bannerAssetKey()).isNotBlank().isNotEqualTo(title.coverAssetKey());
    assertThat(title.seasons()).extracting(Season::number).containsExactly(2);

    List<Episode> episodes = title.seasons().getFirst().episodes();
    assertThat(episodes)
        .extracting(Episode::cowatchEpisodeId)
        .containsExactlyElementsOf(LongStream.rangeClosed(4127, 4138).boxed().toList());
    assertThat(episodes)
        .extracting(Episode::number)
        .containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
    assertThat(episodes)
        .extracting(Episode::episodeId)
        .containsExactlyElementsOf(LongStream.rangeClosed(5127, 5138).boxed().toList());
    assertThat(episodes).allSatisfy(CatalogClientContractTest::assertLinked);
    assertThat(episodes).extracting(Episode::runtimeSec).containsOnly(1_560);
  }

  @Test
  @DisplayName("#57·#58 — A2는 잇지 않은 한국어 이름뿐인 작품, 포스터 둘 다 없음, TMDB 시즌 1의 1~3화다")
  void example() {
    SupportedTitle title = catalogClient().findSupportedTitle(23).orElseThrow();

    assertThat(title.cowatchTitleId()).isEqualTo(23);
    assertThat(title.animeId()).isNull();
    assertThat(title.title()).isEqualTo(new AnimeTitle("예시 작품", null));
    assertThat(title.coverAssetKey()).isNull();
    assertThat(title.bannerAssetKey()).isNull();
    assertThat(title.seasons()).extracting(Season::number).containsExactly(1);

    List<Episode> episodes = title.seasons().getFirst().episodes();
    assertThat(episodes).extracting(Episode::cowatchEpisodeId).containsExactly(2301L, 2302L, 2303L);
    assertThat(episodes).extracting(Episode::number).containsExactly(1, 2, 3);
    assertThat(episodes).extracting(Episode::episodeId).containsOnlyNulls();
  }

  @Test
  @DisplayName("#57·#58 — A2의 2화는 링크가 없어 MISSING이고 3화는 러닝타임이 없다")
  void exampleGaps() {
    List<Episode> episodes =
        catalogClient().findSupportedTitle(23).orElseThrow().seasons().getFirst().episodes();

    assertLinked(episodes.get(0));
    assertThat(episodes.get(1))
        .extracting(Episode::netflixVideoId, Episode::netflixUrl, Episode::urlStatus)
        .containsExactly(null, null, "MISSING");
    assertLinked(episodes.get(2));
    assertThat(episodes.get(0).runtimeSec()).isNotNull();
    assertThat(episodes.get(1).runtimeSec()).isNotNull();
    assertThat(episodes.get(2).runtimeSec()).isNull();
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 26·#66 — A1 n화 links는 NETFLIX(8100020n, 1,560초, 구간 없음)·TVING(E0032783xx, 1,446초, 1화만 오프닝"
          + " 0~11)·COUPANG_PLAY(UUID, /play/<UUID>/episode, 1,440초, 구간 없음) 순이고, A2는 1화 NETFLIX 1,440초·2화 없음·3화"
          + " NETFLIX 길이 없음이다")
  void episodeLinks() {
    List<Episode> a1 =
        catalogClient().findSupportedTitle(17).orElseThrow().seasons().getFirst().episodes();
    for (int number = 1; number <= 12; number++) {
      String netflix = "8100%04d".formatted(200 + number);
      String tving = "E%09d".formatted(3_278_305 + number);
      String coupangPlay =
          number == 1
              ? "21d1ec6a-7c50-402e-acda-8bf722bf65af"
              : "c0c0a000-0000-4000-8000-%012d".formatted(number);
      assertThat(a1.get(number - 1).links())
          .as("A1 %d화", number)
          .containsExactly(
              new EpisodeLink(OttProvider.NETFLIX, netflix, WATCH_URL + netflix, 1_560, null, null),
              new EpisodeLink(
                  OttProvider.TVING,
                  tving,
                  "https://www.tving.com/player/" + tving,
                  1_446,
                  number == 1 ? List.of(0, 11) : null,
                  null),
              new EpisodeLink(
                  OttProvider.COUPANG_PLAY,
                  coupangPlay,
                  "https://www.coupangplay.com/play/" + coupangPlay + "/episode",
                  1_440,
                  null,
                  null));
    }
    assertThat(a1.getFirst().links().get(1).videoId()).isEqualTo("E003278306");
    assertThat(a1.getLast().links().get(1).videoId()).isEqualTo("E003278317");

    List<Episode> a2 =
        catalogClient().findSupportedTitle(23).orElseThrow().seasons().getFirst().episodes();
    assertThat(a2.get(0).links())
        .containsExactly(
            new EpisodeLink(
                OttProvider.NETFLIX, "82000101", WATCH_URL + "82000101", 1_440, null, null));
    assertThat(a2.get(1).links()).isEmpty();
    assertThat(a2.get(2).links())
        .containsExactly(
            new EpisodeLink(
                OttProvider.NETFLIX, "82000103", WATCH_URL + "82000103", null, null, null));
  }

  @Test
  @DisplayName("#57·#58 — 모르는 작품은 empty다")
  void unknownTitle() {
    assertThat(catalogClient().findSupportedTitle(99_999)).isEmpty();
    assertThat(catalogClient().findSupportedTitle(0)).isEmpty();
    assertThat(catalogClient().findSupportedTitle(-1)).isEmpty();
  }

  private static void assertLinked(Episode episode) {
    assertThat(episode.urlStatus()).isEqualTo("OK");
    assertThat(episode.netflixVideoId()).matches("[1-9][0-9]*");
    assertThat(episode.netflixUrl()).isEqualTo(WATCH_URL + episode.netflixVideoId());
  }
}
