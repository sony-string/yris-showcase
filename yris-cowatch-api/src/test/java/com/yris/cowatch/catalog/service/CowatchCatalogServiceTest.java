package com.yris.cowatch.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.catalog.repository.CatalogQueryRepository;
import com.yris.cowatch.catalog.repository.CatalogQueryRepository.EpisodeRow;
import com.yris.cowatch.catalog.repository.CatalogQueryRepository.LinkRow;
import com.yris.cowatch.catalog.repository.CatalogQueryRepository.TitleDetailRow;
import com.yris.cowatch.catalog.repository.CatalogQueryRepository.TitleRow;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.EpisodeLink;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * 표시 이름의 {@code #n}은 {@code yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md} 케이스 표
 * 번호다.
 */
class CowatchCatalogServiceTest {

  private final CatalogQueryRepository repository = mock(CatalogQueryRepository.class);
  private final CowatchCatalogService service = new CowatchCatalogService(repository);

  @ParameterizedTest(name = "#33 ID {0}")
  @ValueSource(longs = {0, -1, Long.MIN_VALUE})
  @DisplayName("#33 — 1보다 작은 ID는 저장소를 부르지 않고 empty다")
  void nonPositiveIdSkipsRepository(long id) {
    assertThat(service.findSupportedTitle(id)).isEmpty();
    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("#33 — 없는 작품은 empty다")
  void missingTitle() {
    when(repository.findPublishedDetail(404)).thenReturn(Optional.empty());

    assertThat(service.findSupportedTitle(404)).isEmpty();
  }

  @Test
  @DisplayName("#36 — DB 읽기가 실패하면 empty가 아니라 예외를 그대로 던진다")
  void propagatesDatabaseFailure() {
    DataAccessResourceFailureException failure = new DataAccessResourceFailureException("down");
    when(repository.findPublishedDetail(7)).thenThrow(failure);

    assertThatThrownBy(() -> service.findSupportedTitle(7)).isSameAs(failure);
  }

  @Test
  @DisplayName("회차를 시즌 번호로 묶고 링크 유무로 ID·주소·상태를 채운다")
  void mapsRowsToContract() {
    when(repository.findPublishedDetail(12))
        .thenReturn(
            Optional.of(
                new TitleDetailRow(
                    new TitleRow(12, 3L, "장송의 프리렌", " "),
                    "cover-key",
                    "banner-key",
                    List.of(
                        new EpisodeRow(501, 1, 1, 4101L, 1_680, List.of(netflix("81700001"))),
                        new EpisodeRow(502, 1, 2, null, null, List.of()),
                        new EpisodeRow(601, 2, 1, 4201L, 1_500, List.of(netflix("81800001")))))));

    SupportedTitle title = service.findSupportedTitle(12).orElseThrow();

    assertThat(title)
        .usingRecursiveComparison()
        .isEqualTo(
            new SupportedTitle(
                12,
                3L,
                new AnimeTitle("장송의 프리렌", null),
                "cover-key",
                "banner-key",
                List.of(
                    new Season(
                        1,
                        List.of(
                            new Episode(
                                501,
                                4101L,
                                1,
                                "81700001",
                                "https://www.netflix.com/watch/81700001",
                                "OK",
                                1_680),
                            new Episode(502, null, 2, null, null, "MISSING", null))),
                    new Season(
                        2,
                        List.of(
                            new Episode(
                                601,
                                4201L,
                                1,
                                "81800001",
                                "https://www.netflix.com/watch/81800001",
                                "OK",
                                1_500))))));
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 22 — TVING 링크 길이가 비면 회차 길이(1560)를, 둘 다 비면 null을 싣고 links는 NETFLIX·TVING 순이다")
  void linkRuntimeFallsBackToEpisode() {
    LinkRow tving = new LinkRow("TVING", "E003278306", null, 0, 11, null, null);

    Episode withEpisodeRuntime =
        CowatchCatalogService.toContract(
            new EpisodeRow(4127, 2, 1, 5127L, 1_560, List.of(tving, netflix("81000201"))));
    Episode withoutRuntime =
        CowatchCatalogService.toContract(new EpisodeRow(4128, 2, 2, null, null, List.of(tving)));

    assertThat(withEpisodeRuntime.links())
        .containsExactly(
            new EpisodeLink(
                OttProvider.NETFLIX,
                "81000201",
                "https://www.netflix.com/watch/81000201",
                1_560,
                null,
                null),
            new EpisodeLink(
                OttProvider.TVING,
                "E003278306",
                "https://www.tving.com/player/E003278306",
                1_560,
                List.of(0, 11),
                null));
    assertThat(withoutRuntime.links()).singleElement().extracting(EpisodeLink::runtimeSec).isNull();
    assertThat(withoutRuntime)
        .extracting(Episode::netflixVideoId, Episode::netflixUrl, Episode::urlStatus)
        .containsExactly(null, null, "MISSING");
  }

  @Test
  @DisplayName("TVING 링크 길이가 있으면 회차 길이 대신 그 값을 싣고 옛 runtimeSec은 회차 길이 그대로다")
  void linkRuntimeWins() {
    Episode episode =
        CowatchCatalogService.toContract(
            new EpisodeRow(
                4127,
                2,
                1,
                null,
                1_560,
                List.of(new LinkRow("TVING", "E003278306", 1_446, null, null, 60, 90))));

    assertThat(episode.runtimeSec()).isEqualTo(1_560);
    assertThat(episode.link(OttProvider.TVING).orElseThrow())
        .extracting(EpisodeLink::runtimeSec, EpisodeLink::openingSec, EpisodeLink::recapSec)
        .containsExactly(1_446, null, List.of(60, 90));
  }

  @Test
  @DisplayName(
      "#66 — 쿠팡플레이 링크는 /play/<회차 UUID>/episode 주소·OTT 길이(1440)로 싣고, links는 NETFLIX·TVING·COUPANG_PLAY 순이다")
  void coupangPlayLinkComesLast() {
    String uuid = "21d1ec6a-7c50-402e-acda-8bf722bf65af";
    Episode episode =
        CowatchCatalogService.toContract(
            new EpisodeRow(
                4127,
                2,
                1,
                null,
                1_560,
                List.of(
                    new LinkRow("COUPANG_PLAY", uuid, 1_440, null, null, null, null),
                    new LinkRow("TVING", "E003278306", null, null, null, null, null),
                    netflix("81000201"))));

    assertThat(episode.links())
        .extracting(EpisodeLink::provider)
        .containsExactly(OttProvider.NETFLIX, OttProvider.TVING, OttProvider.COUPANG_PLAY);
    assertThat(episode.link(OttProvider.COUPANG_PLAY).orElseThrow())
        .isEqualTo(
            new EpisodeLink(
                OttProvider.COUPANG_PLAY,
                uuid,
                "https://www.coupangplay.com/play/" + uuid + "/episode",
                1_440,
                null,
                null));
    assertThat(episode.netflixVideoId()).isEqualTo("81000201");
  }

  private static LinkRow netflix(String videoId) {
    return new LinkRow("NETFLIX", videoId, null, null, null, null, null);
  }

  @Test
  @DisplayName("회차가 없으면 빈 시즌 목록이다")
  void noEpisodes() {
    when(repository.findPublishedDetail(12))
        .thenReturn(
            Optional.of(
                new TitleDetailRow(new TitleRow(12, null, null, null), null, null, List.of())));

    assertThat(service.findSupportedTitle(12).orElseThrow().seasons()).isEmpty();
  }
}
