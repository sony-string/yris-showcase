package com.yris.admin.cowatchschedule.service;

import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitle;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.crossdb.cowatch.repository.CowatchEpisodeLinkRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchEpisodeRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchTitleRepository;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 편성표의 작품·회차 읽기 — 조회의 이름·번호·포스터와 운영 편성 넣기의 검사 재료.
 *
 * <p>읽기 전용 {@code cowatchTransactionManager} 트랜잭션이다. 지운 작품·회차는 없는 것으로 본다({@code
 * CowatchTitleRepository} 규약).
 */
@Service
@Transactional(transactionManager = "cowatchTransactionManager", readOnly = true)
public class ScheduleCatalogReader {

  private static final Comparator<ScheduleEpisode> ORDER =
      Comparator.comparingInt(ScheduleEpisode::seasonNumber)
          .thenComparingInt(ScheduleEpisode::episodeNumber);

  private final CowatchTitleRepository titleRepository;
  private final CowatchEpisodeRepository episodeRepository;
  private final CowatchEpisodeLinkRepository linkRepository;

  public ScheduleCatalogReader(
      CowatchTitleRepository titleRepository,
      CowatchEpisodeRepository episodeRepository,
      CowatchEpisodeLinkRepository linkRepository) {
    this.titleRepository = titleRepository;
    this.episodeRepository = episodeRepository;
    this.linkRepository = linkRepository;
  }

  /** 지우지 않은 작품들 — 없는(지운) 작품은 맵에 없다. */
  public Map<Long, ScheduleTitle> titles(Collection<Long> cowatchTitleIds) {
    Map<Long, ScheduleTitle> titles = new LinkedHashMap<>();
    if (cowatchTitleIds.isEmpty()) {
      return titles;
    }
    titleRepository.findAllById(cowatchTitleIds.stream().distinct().toList()).stream()
        .filter(title -> title.getDeletedAt() == null)
        .forEach(title -> titles.put(title.getId(), toTitle(title)));
    return titles;
  }

  /** 지우지 않은 회차들 — 없는(지운) 회차는 맵에 없다. */
  public Map<Long, ScheduleEpisode> episodes(Collection<Long> cowatchEpisodeIds) {
    Map<Long, ScheduleEpisode> episodes = new LinkedHashMap<>();
    if (cowatchEpisodeIds.isEmpty()) {
      return episodes;
    }
    List<Long> ids = cowatchEpisodeIds.stream().distinct().toList();
    Map<Long, Map<Provider, CowatchEpisodeLink>> links =
        linksOf(linkRepository.findByEpisodeIds(ids));
    episodeRepository.findAllById(ids).stream()
        .filter(episode -> episode.getDeletedAt() == null)
        .forEach(
            episode ->
                episodes.put(
                    episode.getId(),
                    toEpisode(episode, links.getOrDefault(episode.getId(), Map.of()))));
    return episodes;
  }

  /** 운영 편성 검사 재료 — 지우지 않은 작품 하나와 그 지우지 않은 회차 전부, (시즌, 화) 순. */
  public Optional<ScheduleCatalog> catalog(long cowatchTitleId) {
    return titleRepository
        .findLive(cowatchTitleId)
        .map(
            title -> {
              Map<Long, Map<Provider, CowatchEpisodeLink>> links =
                  linksOf(linkRepository.findLiveByTitleId(title.getId()));
              return new ScheduleCatalog(
                  toTitle(title),
                  episodeRepository.findLiveByTitleId(title.getId()).stream()
                      .map(
                          episode ->
                              toEpisode(episode, links.getOrDefault(episode.getId(), Map.of())))
                      .sorted(ORDER)
                      .toList());
            });
  }

  /** 회차 → OTT → 링크 행. 링크는 링크 표에서 읽는다(SPEC-FDH-409-admin §3.6). */
  private static Map<Long, Map<Provider, CowatchEpisodeLink>> linksOf(
      List<CowatchEpisodeLink> links) {
    Map<Long, Map<Provider, CowatchEpisodeLink>> byEpisode = new HashMap<>();
    links.forEach(
        link ->
            byEpisode
                .computeIfAbsent(link.getCowatchEpisodeId(), key -> new EnumMap<>(Provider.class))
                .put(link.getProvider(), link));
    return byEpisode;
  }

  private static ScheduleTitle toTitle(CowatchTitle title) {
    return new ScheduleTitle(
        title.getId(), title.getTitleKo(), title.isPublished(), title.getCoverAssetKey());
  }

  private static ScheduleEpisode toEpisode(
      CowatchEpisode episode, Map<Provider, CowatchEpisodeLink> links) {
    CowatchEpisodeLink netflix = links.get(Provider.NETFLIX);
    CowatchEpisodeLink tving = links.get(Provider.TVING);
    CowatchEpisodeLink coupangPlay = links.get(Provider.COUPANG_PLAY);
    return new ScheduleEpisode(
        episode.getId(),
        episode.getCowatchTitleId(),
        episode.getSeasonNumber(),
        episode.getEpisodeNumber(),
        netflix == null || netflix.getVideoId() == null ? null : Long.valueOf(netflix.getVideoId()),
        episode.getRuntimeSec(),
        episode.getTmdbRuntimeMin(),
        tving == null ? null : tving.getVideoId(),
        tving == null ? null : tving.getRuntimeSec(),
        coupangPlay == null ? null : coupangPlay.getVideoId(),
        coupangPlay == null ? null : coupangPlay.getRuntimeSec());
  }

  /**
   * 작품 하나.
   *
   * @param titleKo 한국어 이름 — 없으면 null
   * @param coverAssetKey 목록용 포스터 키 — 없으면 null
   */
  public record ScheduleTitle(
      long cowatchTitleId, String titleKo, boolean published, String coverAssetKey) {}

  /**
   * 회차 하나.
   *
   * @param netflixVideoId 넷플릭스 회차 id — 링크가 없으면 null
   * @param runtimeSec 저장 러닝타임(초) — 없으면 null
   * @param tmdbRuntimeMin TMDB 러닝타임(분) — 없으면 null
   * @param tvingVideoId TVING 회차 코드 — 링크가 없으면 null
   * @param tvingRuntimeSec TVING 링크 행 길이(초) — 없으면 null
   * @param coupangPlayVideoId 쿠팡플레이 회차 UUID — 링크가 없으면 null
   * @param coupangPlayRuntimeSec 쿠팡플레이 링크 행 길이(초) — 없으면 null
   */
  public record ScheduleEpisode(
      long cowatchEpisodeId,
      long cowatchTitleId,
      int seasonNumber,
      int episodeNumber,
      Long netflixVideoId,
      Integer runtimeSec,
      Integer tmdbRuntimeMin,
      String tvingVideoId,
      Integer tvingRuntimeSec,
      String coupangPlayVideoId,
      Integer coupangPlayRuntimeSec) {

    /** 넷플릭스·TVING만 아는 모양 — 쿠팡플레이 링크 없음. */
    public ScheduleEpisode(
        long cowatchEpisodeId,
        long cowatchTitleId,
        int seasonNumber,
        int episodeNumber,
        Long netflixVideoId,
        Integer runtimeSec,
        Integer tmdbRuntimeMin,
        String tvingVideoId,
        Integer tvingRuntimeSec) {
      this(
          cowatchEpisodeId,
          cowatchTitleId,
          seasonNumber,
          episodeNumber,
          netflixVideoId,
          runtimeSec,
          tmdbRuntimeMin,
          tvingVideoId,
          tvingRuntimeSec,
          null,
          null);
    }

    /** 넷플릭스만 아는 옛 모양 — TVING 링크 없음. */
    public ScheduleEpisode(
        long cowatchEpisodeId,
        long cowatchTitleId,
        int seasonNumber,
        int episodeNumber,
        Long netflixVideoId,
        Integer runtimeSec,
        Integer tmdbRuntimeMin) {
      this(
          cowatchEpisodeId,
          cowatchTitleId,
          seasonNumber,
          episodeNumber,
          netflixVideoId,
          runtimeSec,
          tmdbRuntimeMin,
          null,
          null,
          null,
          null);
    }

    /** 그 OTT 링크(사라짐 아님)가 있나. */
    public boolean hasLink(Provider provider) {
      return switch (provider) {
        case NETFLIX -> netflixVideoId != null;
        case TVING -> tvingVideoId != null;
        case COUPANG_PLAY -> coupangPlayVideoId != null;
      };
    }

    /** 그 OTT 링크 행 길이(초) — 넷플릭스는 링크 길이가 없어 늘 null. */
    public Integer linkRuntimeSec(Provider provider) {
      return switch (provider) {
        case NETFLIX -> null;
        case TVING -> tvingRuntimeSec;
        case COUPANG_PLAY -> coupangPlayRuntimeSec;
      };
    }
  }

  /** 작품과 그 지우지 않은 회차 — (시즌, 화) 오름차순. */
  public record ScheduleCatalog(ScheduleTitle title, List<ScheduleEpisode> episodes) {

    public ScheduleCatalog {
      episodes = List.copyOf(episodes);
    }
  }
}
