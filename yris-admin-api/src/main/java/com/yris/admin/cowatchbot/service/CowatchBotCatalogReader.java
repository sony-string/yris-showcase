package com.yris.admin.cowatchbot.service;

import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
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
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 같이보기 작품·회차 읽기 — 봇 설정 검사와 목록·상세의 작품 칸 재료(SPEC-FDH-307-admin-be §3.2·§3.7 · LD-17).
 *
 * <p>읽기 전용 {@code cowatchTransactionManager} 트랜잭션이다. 어드민 쓰기 트랜잭션 앞에서 먼저 끝낸다 — 한 트랜잭션에 두 DB 를 섞지
 * 않는다. 지운 작품은 없는 것으로 본다.
 */
@Service
@Transactional(transactionManager = "cowatchTransactionManager", readOnly = true)
public class CowatchBotCatalogReader {

  private static final Comparator<CatalogTitle.CatalogEpisode> ORDER =
      Comparator.comparingInt(CatalogTitle.CatalogEpisode::seasonNumber)
          .thenComparingInt(CatalogTitle.CatalogEpisode::episodeNumber);

  private final CowatchTitleRepository titleRepository;
  private final CowatchEpisodeRepository episodeRepository;
  private final CowatchEpisodeLinkRepository linkRepository;

  public CowatchBotCatalogReader(
      CowatchTitleRepository titleRepository,
      CowatchEpisodeRepository episodeRepository,
      CowatchEpisodeLinkRepository linkRepository) {
    this.titleRepository = titleRepository;
    this.episodeRepository = episodeRepository;
    this.linkRepository = linkRepository;
  }

  /** 지우지 않은 작품 하나와 그 회차. */
  public Optional<CatalogTitle> load(long cowatchTitleId) {
    return titleRepository.findLive(cowatchTitleId).map(this::toCatalog);
  }

  /** 여러 작품 — 목록 한 번에 쓴다. 없는(지운) 작품은 맵에 없다. */
  public Map<Long, CatalogTitle> loadAll(Collection<Long> cowatchTitleIds) {
    Map<Long, CatalogTitle> titles = new LinkedHashMap<>();
    for (Long id : cowatchTitleIds.stream().distinct().toList()) {
      titleRepository.findLive(id).ifPresent(title -> titles.put(id, toCatalog(title)));
    }
    return titles;
  }

  /** 회차 링크는 링크 표에서 읽는다(SPEC-FDH-409-admin §3.6). */
  private CatalogTitle toCatalog(CowatchTitle title) {
    Map<Long, Map<Provider, String>> videoIds = new HashMap<>();
    linkRepository
        .findLiveByTitleId(title.getId())
        .forEach(
            link -> {
              if (link.isLinked()) {
                videoIds
                    .computeIfAbsent(
                        link.getCowatchEpisodeId(), key -> new EnumMap<>(Provider.class))
                    .put(link.getProvider(), link.getVideoId());
              }
            });
    return new CatalogTitle(
        title.getId(),
        title.getTitleKo(),
        title.isPublished(),
        episodeRepository.findLiveByTitleId(title.getId()).stream()
            .map(episode -> toEpisode(episode, videoIds.getOrDefault(episode.getId(), Map.of())))
            .sorted(ORDER)
            .toList());
  }

  private static CatalogTitle.CatalogEpisode toEpisode(
      CowatchEpisode episode, Map<Provider, String> videoIds) {
    String netflix = videoIds.get(Provider.NETFLIX);
    return new CatalogTitle.CatalogEpisode(
        episode.getId(),
        episode.getSeasonNumber(),
        episode.getEpisodeNumber(),
        episode.getTitleKo(),
        netflix == null ? null : Long.valueOf(netflix),
        episode.getRuntimeSec(),
        videoIds.get(Provider.TVING),
        videoIds.get(Provider.COUPANG_PLAY));
  }
}
