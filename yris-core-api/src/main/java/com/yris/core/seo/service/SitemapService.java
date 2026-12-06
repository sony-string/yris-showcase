package com.yris.core.seo.service;

import com.yris.core.anime.service.AnimeListService;
import com.yris.core.common.Language;
import com.yris.core.common.exception.ResourceNotFoundException;
import com.yris.core.guide.dto.interdomain.query.EpisodeListQuery;
import com.yris.core.guide.dto.interdomain.query.GuideViewabilityQuery;
import com.yris.core.guide.dto.interdomain.result.EpisodeItemResult;
import com.yris.core.guide.dto.interdomain.result.EpisodeListResult;
import com.yris.core.guide.dto.interdomain.result.EpisodePointResult;
import com.yris.core.guide.dto.interdomain.result.SeasonEpisodesResult;
import com.yris.core.guide.service.EpisodeListService;
import com.yris.core.guide.service.GuideViewabilityService;
import com.yris.core.seo.dto.interdomain.result.SitemapIndexResult;
import com.yris.core.seo.dto.interdomain.result.SitemapIndexResult.Sitemap;
import com.yris.core.seo.dto.interdomain.result.SitemapResult;
import com.yris.core.seo.dto.interdomain.result.SitemapResult.Page;
import com.yris.core.seo.repository.GuidePublicationRepository;
import com.yris.core.seo.repository.GuidePublicationRepository.PublicationKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 검색엔진용 주소 목록(sitemap)에 실을 사용자 웹 화면을 고른다 — 목차, 고정 공개 화면 파일, 작품별 가이드 파일.
 *
 * <p>목차는 고정 화면 파일과, 공개 작품 목록에 있고 볼 수 있는 가이드가 없다고 판정되지 않은 작품마다 파일 하나를 가리킨다. 작품별로 나누면 검색엔진 관리 도구가
 * 파일마다 색인 수를 따로 보여 주고, 작품이 늘어도 파일이 하나씩 늘 뿐이다.
 *
 * <p>가이드는 게시 상한까지의 공개 회차만 싣는다. 상한 뒤 회차와 게시 이력이 없는 작품의 회차는 웹이 「준비 중」으로 그리며 검색 제외 표시를 다는 화면이다. 회차 목록과
 * 상한은 회차 선택 창이 쓰는 조회를 그대로 쓴다 — 가려진 회차를 빼는 규칙과 상한을 (시즌, 회차)로 바꾸는 규칙이 화면과 갈리지 않게.
 *
 * <p><b>한 작품의 실패는 그 작품 파일에만 남는다.</b> 목차는 회차 목록을 읽지 않으므로 작품 하나의 저장소 실패가 목차를 막지 않는다. 작품 파일은 실패를 오류로
 * 낸다 — 빈 목록을 200으로 내보내면 검색엔진이 그 작품의 가이드가 사라진 것으로 받아 간다. 오류 응답이면 그 파일만 나중에 다시 받는다. 회차 목록 조회는 게시 상한을
 * 못 읽어도 상한만 비우고 던지지 않으므로, 가이드가 있다고 판정된 작품의 상한이 비면 여기서 실패로 본다. 작품 목록 자체를 못 읽는 실패도 같은 이유로 그대로 던진다.
 *
 * <p><b>수정일(lastmod)</b>: 가이드 주소는 그 회차·언어의 게시 시각과 내용 기준일({@link SeoProperties#contentEpoch()}) 중 늦은
 * 값이다. 내용 기준일은 가이드 첫 HTML에 본문을 처음 실은 날이라, 그 전 게시분을 채워 넣지 않아도 모든 가이드 주소에 맞는 값이 선다. 작품 파일의 수정일은 그 작품의
 * 가장 늦은 게시 시각과 내용 기준일 중 늦은 값이다. 고정 화면에는 달지 않는다.
 *
 * <p>트랜잭션을 열지 않는다. 게시본 저장소 응답을 기다리는 동안 DB 커넥션을 쥘 이유가 없다.
 */
@Service
public class SitemapService {

  /** 로그인 없이 열리고 검색에 내보내는 고정 화면 — 사용자 웹의 경로 그대로다. */
  private static final List<String> FIXED_PATHS =
      List.of("/", "/anime", "/cowatch", "/support", "/policies/terms", "/policies/privacy-policy");

  /** 고정 화면 파일의 경로 — 가이드 웹 CloudFront가 {@code /sitemaps/*}를 이 서버의 {@code /v1/sitemaps/*}로 넘긴다. */
  private static final String MAIN_SITEMAP_PATH = "/sitemaps/main.xml";

  private static final String ANIME_SITEMAP_PATH = "/sitemaps/anime-%d.xml";

  /** 회차 목록 조회가 표시 언어를 요구할 뿐이다 — 주소에는 회차 제목이 들어가지 않아 어느 언어든 결과가 같다. */
  private static final String LOOKUP_LANG = Language.KO.code();

  private final AnimeListService animeListService;
  private final GuideViewabilityService guideViewabilityService;
  private final EpisodeListService episodeListService;
  private final GuidePublicationRepository publicationRepository;
  private final Instant contentEpoch;
  private final String webOrigin;

  /**
   * @param webOrigin 사용자 웹 오리진. 로그인 후 사용자를 돌려보내는 주소와 같은 설정을 읽는다 — 사용자 웹의 주소를 정하는 설정이 그 하나뿐이라, 웹 주소를
   *     옮길 때 sitemap이 따로 남지 않는다.
   */
  public SitemapService(
      AnimeListService animeListService,
      GuideViewabilityService guideViewabilityService,
      EpisodeListService episodeListService,
      GuidePublicationRepository publicationRepository,
      SeoProperties seoProperties,
      @Value("${yris.auth.oauth.web-base-url}") String webOrigin) {
    this.animeListService = animeListService;
    this.guideViewabilityService = guideViewabilityService;
    this.episodeListService = episodeListService;
    this.publicationRepository = publicationRepository;
    this.contentEpoch = seoProperties.contentEpoch();
    this.webOrigin = webOrigin;
  }

  /** 목차 — 고정 화면 파일을 맨 앞에, 그 뒤로 작품 파일을 공개 작품 목록 순서대로. */
  public SitemapIndexResult buildIndex() {
    List<Long> animeIds = listing().animeIds();
    Map<Long, Instant> latest = publicationRepository.findLatestByAnime(animeIds);
    List<Sitemap> sitemaps = new ArrayList<>();
    sitemaps.add(new Sitemap(webOrigin + MAIN_SITEMAP_PATH, null));
    for (long animeId : animeIds) {
      sitemaps.add(
          new Sitemap(
              webOrigin + ANIME_SITEMAP_PATH.formatted(animeId),
              laterOf(latest.get(animeId), contentEpoch)));
    }
    return new SitemapIndexResult(List.copyOf(sitemaps));
  }

  /** 고정 화면 파일 — 수정일을 달지 않는다. */
  public SitemapResult buildMain() {
    return new SitemapResult(
        FIXED_PATHS.stream().map(path -> Page.withoutLastModified(webOrigin + path)).toList());
  }

  /**
   * 작품 파일 — 게시 상한까지의 공개 회차 가이드.
   *
   * @return 판정하지 못해 목차에 실었는데 게시 상한이 없는 작품은 항목 없는 목록이다
   * @throws ResourceNotFoundException 목차에 싣지 않는 작품 — 공개 목록에 없거나 볼 수 있는 가이드가 없다고 판정된 작품
   * @throws IllegalStateException 가이드가 있다고 판정된 작품의 게시 상한을 읽지 못했을 때
   */
  public SitemapResult buildAnime(long animeId) {
    Listing listing = listing();
    if (!listing.animeIds().contains(animeId)) {
      throw new ResourceNotFoundException("sitemap 목차에 싣지 않는 작품이다: animeId=" + animeId);
    }
    boolean judgedViewable = Boolean.TRUE.equals(listing.viewableByAnimeId().get(animeId));
    return new SitemapResult(guidePages(animeId, judgedViewable));
  }

  /**
   * 목차에 싣는 작품 — 공개 작품 목록에서 「볼 수 있는 가이드 없음」으로 판정된 작품만 뺀다.
   *
   * <p>판정하지 못한 작품은 빼지 않는다. 저장소가 잠깐 늦었다고 작품 파일이 목차에서 사라지면, 검색엔진은 그 파일의 가이드까지 잊는다. 그 작품의 가이드 유무는 작품
   * 파일이 회차 목록의 상한으로 다시 가른다.
   */
  private Listing listing() {
    List<Long> animeIds = animeListService.findPublishedAnimeIds().animeIds();
    Map<Long, Boolean> viewable =
        guideViewabilityService.find(new GuideViewabilityQuery(animeIds)).viewableByAnimeId();
    List<Long> listed =
        animeIds.stream().filter(animeId -> !Boolean.FALSE.equals(viewable.get(animeId))).toList();
    return new Listing(listed, viewable);
  }

  /**
   * @param judgedViewable 가이드가 있다고 판정된 작품인가 — 그런데 게시 상한이 비면 상한을 읽지 못한 것이다
   */
  private List<Page> guidePages(long animeId, boolean judgedViewable) {
    EpisodeListResult episodes =
        episodeListService.load(new EpisodeListQuery(animeId, LOOKUP_LANG));
    EpisodePointResult ceiling = episodes.publishedCeiling();
    if (ceiling == null) {
      if (judgedViewable) {
        // 경고는 회차 목록 조회가 작품 id와 함께 이미 남겼다.
        throw new IllegalStateException(
            "가이드가 있는 작품의 게시 상한을 읽지 못해 sitemap 작품 파일을 만들지 못했습니다: animeId=" + animeId);
      }
      return List.of();
    }
    Map<PublicationKey, Instant> published = publicationRepository.findByAnime(animeId);
    List<Page> pages = new ArrayList<>();
    for (SeasonEpisodesResult season : episodes.seasons()) {
      for (EpisodeItemResult episode : season.episodes()) {
        if (withinCeiling(season.seasonNumber(), episode.episodeNumber(), ceiling)) {
          pages.add(
              new Page(
                  "%s/anime/%d/guide/%d/%d"
                      .formatted(
                          webOrigin, animeId, season.seasonNumber(), episode.episodeNumber()),
                  lastModified(published, episode.absoluteNumber())));
        }
      }
    }
    return pages;
  }

  /** 언어마다 그 회차의 게시 시각과 내용 기준일 중 늦은 값 — 둘 다 없으면 그 언어는 비운다. */
  private Map<Language, Instant> lastModified(
      Map<PublicationKey, Instant> published, int boundaryN) {
    Map<Language, Instant> lastModified = new EnumMap<>(Language.class);
    for (Language language : Language.values()) {
      Instant value =
          laterOf(published.get(new PublicationKey(boundaryN, language.code())), contentEpoch);
      if (value != null) {
        lastModified.put(language, value);
      }
    }
    return lastModified;
  }

  private static Instant laterOf(Instant a, Instant b) {
    if (a == null) {
      return b;
    }
    if (b == null) {
      return a;
    }
    return a.isAfter(b) ? a : b;
  }

  /** (시즌, 회차) 사전순 비교 — 앞 시즌의 회차는 회차 번호와 무관하게 상한 이내다. */
  private static boolean withinCeiling(int season, int episode, EpisodePointResult ceiling) {
    return season < ceiling.seasonNumber()
        || (season == ceiling.seasonNumber() && episode <= ceiling.episodeNumber());
  }

  /**
   * @param animeIds 목차에 싣는 작품, 공개 작품 목록 순서
   * @param viewableByAnimeId 가이드 유무 판정 — 맵에 없는 작품은 판정하지 못한 것이다
   */
  private record Listing(List<Long> animeIds, Map<Long, Boolean> viewableByAnimeId) {}
}
