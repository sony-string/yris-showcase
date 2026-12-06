package com.yris.core.seo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.core.anime.dto.interdomain.result.PublishedAnimeIdsResult;
import com.yris.core.anime.service.AnimeListService;
import com.yris.core.common.Language;
import com.yris.core.common.exception.ResourceNotFoundException;
import com.yris.core.guide.dto.interdomain.query.EpisodeListQuery;
import com.yris.core.guide.dto.interdomain.result.EpisodeItemResult;
import com.yris.core.guide.dto.interdomain.result.EpisodeListResult;
import com.yris.core.guide.dto.interdomain.result.EpisodePointResult;
import com.yris.core.guide.dto.interdomain.result.GuideViewabilityResult;
import com.yris.core.guide.dto.interdomain.result.SeasonEpisodesResult;
import com.yris.core.guide.exception.GuideNotFoundException;
import com.yris.core.guide.service.EpisodeListService;
import com.yris.core.guide.service.GuideViewabilityService;
import com.yris.core.seo.dto.interdomain.result.SitemapIndexResult.Sitemap;
import com.yris.core.seo.dto.interdomain.result.SitemapResult.Page;
import com.yris.core.seo.repository.GuidePublicationRepository;
import com.yris.core.seo.repository.GuidePublicationRepository.PublicationKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatcher;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * sitemap에 실을 화면 고르기 — 목차의 작품 고르기, 고정 화면 파일, 작품 파일의 게시 상한, 작품 파일의 실패.
 *
 * <p>회차 목록 조회는 대역이다. 가려진 회차를 목록에서 빼는 것은 그 조회의 몫이라, 여기서는 목록에 없는 회차를 상한 범위로 지어내지 않는지를 본다. 실제 작품 축에서
 * 가려진 회차가 빠지는지는 통합 테스트가 본다.
 */
@ExtendWith(MockitoExtension.class)
class SitemapServiceTest {

  private static final String ORIGIN = "https://yris.live";
  private static final long FRIEREN = 6L;
  private static final long KONOSUBA = 7L;

  @Mock private AnimeListService animeListService;
  @Mock private GuideViewabilityService guideViewabilityService;
  @Mock private EpisodeListService episodeListService;
  @Mock private GuidePublicationRepository publicationRepository;

  private SitemapService service;

  @BeforeEach
  void setUp() {
    service = serviceWithEpoch(null);
  }

  private SitemapService serviceWithEpoch(Instant contentEpoch) {
    return new SitemapService(
        animeListService,
        guideViewabilityService,
        episodeListService,
        publicationRepository,
        new SeoProperties(ORIGIN + "/index.html", Duration.ofMinutes(1), contentEpoch),
        ORIGIN);
  }

  @Test
  @DisplayName("고정 화면 파일은 공개 화면 여섯을 싣는다")
  void mainSitemapListsFixedPages() {
    assertThat(service.buildMain().pageUrls())
        .containsExactly(
            ORIGIN + "/",
            ORIGIN + "/anime",
            ORIGIN + "/cowatch",
            ORIGIN + "/support",
            ORIGIN + "/policies/terms",
            ORIGIN + "/policies/privacy-policy");
  }

  @Nested
  @DisplayName("목차")
  class Index {

    @Test
    @DisplayName("고정 화면 파일을 맨 앞에, 작품 파일을 공개 작품 목록 순서대로 웹 주소로 싣는다")
    void mainFirstThenAnimeInListOrder() {
      givenPublished(KONOSUBA, FRIEREN);
      givenViewability(Map.of(KONOSUBA, true, FRIEREN, true));

      assertThat(service.buildIndex().sitemapUrls())
          .containsExactly(
              ORIGIN + "/sitemaps/main.xml",
              ORIGIN + "/sitemaps/anime-" + KONOSUBA + ".xml",
              ORIGIN + "/sitemaps/anime-" + FRIEREN + ".xml");
    }

    @Test
    @DisplayName("볼 수 있는 가이드가 없다고 판정된 작품은 빼고, 판정하지 못한 작품은 싣는다")
    void skipsOnlyAnimeJudgedWithoutGuides() {
      givenPublished(FRIEREN, KONOSUBA);
      givenViewability(Map.of(FRIEREN, false));

      assertThat(service.buildIndex().sitemapUrls())
          .containsExactly(
              ORIGIN + "/sitemaps/main.xml", ORIGIN + "/sitemaps/anime-" + KONOSUBA + ".xml");
    }

    @Test
    @DisplayName("회차 목록을 읽지 않는다 — 작품 하나의 저장소 실패가 목차를 막지 않는다")
    void doesNotReadEpisodeLists() {
      givenPublished(FRIEREN);
      givenViewability(Map.of(FRIEREN, true));

      service.buildIndex();

      then(episodeListService).should(never()).load(any());
    }
  }

  @Nested
  @DisplayName("작품 파일의 게시 상한")
  class Ceiling {

    @Test
    @DisplayName("상한까지 시즌을 넘어 싣고, 앞 시즌 회차는 번호가 상한 회차보다 커도 싣는다")
    void cutsOffAtTheCeilingAcrossSeasons() {
      givenPublished(FRIEREN);
      givenViewability(Map.of(FRIEREN, true));
      givenEpisodes(FRIEREN, ceiling(2, 2), season(1, 1, 2, 3), season(2, 1, 2, 3));

      assertThat(animeSitemap(FRIEREN))
          .containsExactly(
              guide(FRIEREN, 1, 1),
              guide(FRIEREN, 1, 2),
              guide(FRIEREN, 1, 3),
              guide(FRIEREN, 2, 1),
              guide(FRIEREN, 2, 2));
    }

    @Test
    @DisplayName("상한 이내라도 회차 목록에 없는 회차(가려진 회차)는 싣지 않는다")
    void closedEpisodesAbsent() {
      givenPublished(FRIEREN);
      givenViewability(Map.of(FRIEREN, true));
      givenEpisodes(FRIEREN, ceiling(1, 5), season(1, 1, 2, 4, 5, 6));

      assertThat(animeSitemap(FRIEREN))
          .containsExactly(
              guide(FRIEREN, 1, 1),
              guide(FRIEREN, 1, 2),
              guide(FRIEREN, 1, 4),
              guide(FRIEREN, 1, 5))
          .doesNotContain(guide(FRIEREN, 1, 3));
    }

    @Test
    @DisplayName("판정하지 못해 목차에 실은 작품에 게시 상한이 없으면 항목 없는 목록이다")
    void undecidedWithoutCeilingIsEmpty() {
      givenPublished(FRIEREN);
      givenViewability(Map.of());
      givenEpisodes(FRIEREN, null, season(1, 1, 2, 3));

      assertThat(animeSitemap(FRIEREN)).isEmpty();
    }
  }

  @Nested
  @DisplayName("목차에 없는 작품")
  class NotListed {

    @Test
    @DisplayName("볼 수 있는 가이드가 없다고 판정된 작품은 찾을 수 없고 회차 목록을 읽지 않는다")
    void judgedWithoutGuides() {
      givenPublished(FRIEREN);
      givenViewability(Map.of(FRIEREN, false));

      assertThatThrownBy(() -> service.buildAnime(FRIEREN))
          .isInstanceOf(ResourceNotFoundException.class);
      then(episodeListService).should(never()).load(any());
    }

    @Test
    @DisplayName("공개 작품 목록에 없는 작품은 찾을 수 없다")
    void notPublished() {
      givenPublished(KONOSUBA);
      givenViewability(Map.of(KONOSUBA, true));

      assertThatThrownBy(() -> service.buildAnime(FRIEREN))
          .isInstanceOf(ResourceNotFoundException.class);
      then(episodeListService).should(never()).load(any());
    }
  }

  @Nested
  @DisplayName("작품 파일의 실패")
  class Failure {

    @Test
    @DisplayName("가이드가 있다고 판정된 작품의 게시 상한이 비면 상한을 못 읽은 것이라 빈 목록 대신 실패한다")
    void missingCeilingOfViewableAnimeFails() {
      givenPublished(FRIEREN);
      givenViewability(Map.of(FRIEREN, true));
      givenEpisodes(FRIEREN, null, season(1, 1, 2, 3));

      assertThatThrownBy(() -> service.buildAnime(FRIEREN))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("animeId=" + FRIEREN);
    }

    @Test
    @DisplayName("회차 목록 조회의 실패를 그대로 던진다")
    void episodeListFailurePropagates() {
      givenPublished(FRIEREN);
      givenViewability(Map.of(FRIEREN, true));
      given(episodeListService.load(argThat(animeIs(FRIEREN))))
          .willThrow(new GuideNotFoundException());

      assertThatThrownBy(() -> service.buildAnime(FRIEREN))
          .isInstanceOf(GuideNotFoundException.class);
    }
  }

  @Nested
  @DisplayName("수정일")
  class LastModified {

    private final Instant epoch = Instant.parse("2026-10-28T00:00:00Z");
    private final Instant republished = Instant.parse("2026-11-02T09:30:00Z");

    @Test
    @DisplayName("가이드 주소는 언어마다 그 회차의 게시 시각과 내용 기준일 중 늦은 값이다")
    void guideUsesLaterOfPublicationAndEpoch() {
      service = serviceWithEpoch(epoch);
      givenPublished(FRIEREN);
      givenViewability(Map.of(FRIEREN, true));
      givenEpisodes(FRIEREN, ceiling(1, 2), season(1, 1, 2));
      // 통산 번호는 회차 번호로 채웠다 — 2화의 한국어만 다시 게시됐다.
      given(publicationRepository.findByAnime(FRIEREN))
          .willReturn(Map.of(new PublicationKey(2, "ko"), republished));

      List<Page> pages = service.buildAnime(FRIEREN).pages();

      assertThat(pages.get(0).lastModified())
          .containsExactlyInAnyOrderEntriesOf(Map.of(Language.KO, epoch, Language.EN, epoch));
      assertThat(pages.get(1).lastModified())
          .containsExactlyInAnyOrderEntriesOf(Map.of(Language.KO, republished, Language.EN, epoch));
    }

    @Test
    @DisplayName("게시 시각도 내용 기준일도 없으면 수정일을 달지 않는다")
    void noLastModifiedWithoutEitherSource() {
      givenPublished(FRIEREN);
      givenViewability(Map.of(FRIEREN, true));
      givenEpisodes(FRIEREN, ceiling(1, 1), season(1, 1));

      assertThat(service.buildAnime(FRIEREN).pages())
          .singleElement()
          .satisfies(page -> assertThat(page.lastModified()).isEmpty());
    }

    @Test
    @DisplayName("목차의 작품 파일은 그 작품의 가장 늦은 게시 시각과 내용 기준일 중 늦은 값이고, 고정 화면 파일에는 달지 않는다")
    void indexUsesLatestPublicationPerAnime() {
      service = serviceWithEpoch(epoch);
      givenPublished(FRIEREN, KONOSUBA);
      givenViewability(Map.of(FRIEREN, true, KONOSUBA, true));
      given(publicationRepository.findLatestByAnime(List.of(FRIEREN, KONOSUBA)))
          .willReturn(Map.of(KONOSUBA, republished));

      assertThat(service.buildIndex().sitemaps())
          .containsExactly(
              new Sitemap(ORIGIN + "/sitemaps/main.xml", null),
              new Sitemap(ORIGIN + "/sitemaps/anime-" + FRIEREN + ".xml", epoch),
              new Sitemap(ORIGIN + "/sitemaps/anime-" + KONOSUBA + ".xml", republished));
    }

    @Test
    @DisplayName("고정 화면 파일에는 수정일을 달지 않는다")
    void mainHasNoLastModified() {
      service = serviceWithEpoch(epoch);

      assertThat(service.buildMain().pages())
          .allSatisfy(page -> assertThat(page.lastModified()).isEmpty());
    }
  }

  private List<String> animeSitemap(long animeId) {
    return service.buildAnime(animeId).pageUrls();
  }

  private void givenPublished(Long... animeIds) {
    given(animeListService.findPublishedAnimeIds())
        .willReturn(new PublishedAnimeIdsResult(List.of(animeIds)));
  }

  private void givenViewability(Map<Long, Boolean> viewable) {
    given(guideViewabilityService.find(any())).willReturn(new GuideViewabilityResult(viewable));
  }

  private void givenEpisodes(
      long animeId, EpisodePointResult ceiling, SeasonEpisodesResult... seasons) {
    given(episodeListService.load(argThat(animeIs(animeId))))
        .willReturn(new EpisodeListResult(List.of(seasons), ceiling));
  }

  /** 스텁을 겹쳐 걸 때 앞 스텁의 매처가 빈 인자를 받으므로 null을 견딘다. */
  private static ArgumentMatcher<EpisodeListQuery> animeIs(long animeId) {
    return query -> query != null && query.animeId() == animeId;
  }

  private static EpisodePointResult ceiling(int season, int episode) {
    return new EpisodePointResult(season, episode);
  }

  /** 통산 번호·회차 id는 주소와 무관해 회차 번호로 채운다. */
  private static SeasonEpisodesResult season(int seasonNumber, int... episodeNumbers) {
    return new SeasonEpisodesResult(
        seasonNumber,
        Arrays.stream(episodeNumbers)
            .mapToObj(episode -> new EpisodeItemResult(episode, null, episode, episode, episode))
            .toList());
  }

  private static String guide(long animeId, int season, int episode) {
    return "%s/anime/%d/guide/%d/%d".formatted(ORIGIN, animeId, season, episode);
  }
}
