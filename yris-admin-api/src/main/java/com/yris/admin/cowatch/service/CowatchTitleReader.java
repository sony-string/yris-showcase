package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitlePageResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.CowatchOttTitle;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitle;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitleOttStatus;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.crossdb.cowatch.repository.CowatchEpisodeLinkRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchEpisodeRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchEpisodeRepository.EpisodeCounts;
import com.yris.admin.crossdb.cowatch.repository.CowatchOttTitleRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchTitleOttStatusRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchTitleRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code yris_cowatch} 읽기 경계 — 흐름 빈이 외부 호출 전·후에 부르는 조회를 모은다(§5.4).
 *
 * <p>여기서 읽은 엔티티는 트랜잭션이 끝나면 분리된다. 흐름은 그 값을 판단(선검사·미리 모으기 계산)에만 쓰고, 쓰기는 {@link CowatchTitleWriter}가
 * 작품 행을 잠근 뒤 다시 읽어 한다(LD-2).
 */
@Service
@Transactional(transactionManager = "cowatchTransactionManager", readOnly = true)
public class CowatchTitleReader {

  private final CowatchTitleRepository titleRepository;
  private final CowatchOttTitleRepository ottTitleRepository;
  private final CowatchEpisodeRepository episodeRepository;
  private final CowatchEpisodeLinkRepository linkRepository;
  private final CowatchTitleOttStatusRepository statusRepository;
  private final CowatchTitleAssembler assembler;

  public CowatchTitleReader(
      CowatchTitleRepository titleRepository,
      CowatchOttTitleRepository ottTitleRepository,
      CowatchEpisodeRepository episodeRepository,
      CowatchEpisodeLinkRepository linkRepository,
      CowatchTitleOttStatusRepository statusRepository,
      CowatchTitleAssembler assembler) {
    this.titleRepository = titleRepository;
    this.ottTitleRepository = ottTitleRepository;
    this.episodeRepository = episodeRepository;
    this.linkRepository = linkRepository;
    this.statusRepository = statusRepository;
    this.assembler = assembler;
  }

  /**
   * 작품 한 벌의 현재 모습 — 붙은 OTT 작품(넷플릭스 먼저·붙인 순), 회차(통산 순), 링크 행, 상태 행. 읽기·판정은 새 표만 본다(LD-2).
   *
   * @param episodes 분리된 엔티티다. 판단에만 쓰고 고치지 않는다
   */
  public record Snapshot(
      CowatchTitle title,
      List<CowatchOttTitle> ottTitles,
      List<CowatchEpisode> episodes,
      List<CowatchEpisodeLink> links,
      List<CowatchTitleOttStatus> statuses) {

    /** 그 OTT의 붙은 작품, 붙인 순. */
    public List<CowatchOttTitle> attached(Provider provider) {
      return ottTitles.stream().filter(row -> row.getProvider() == provider).toList();
    }

    public Optional<CowatchOttTitle> attachedByExternalId(Provider provider, String externalId) {
      return attached(provider).stream()
          .filter(row -> row.getExternalId().equals(externalId))
          .findFirst();
    }

    public Optional<CowatchOttTitle> attachedByNetflixId(long netflixTitleId) {
      return attachedByExternalId(Provider.NETFLIX, Long.toString(netflixTitleId));
    }

    public Optional<CowatchEpisode> episode(long cowatchEpisodeId) {
      return episodes.stream().filter(row -> row.getId() == cowatchEpisodeId).findFirst();
    }

    /** 통산 순 칸 — 그 OTT 링크 행과 짝지은 것. 분리된 엔티티라 미리보기 계산에만 쓴다. */
    List<OttMerge.Slot> slots(Provider provider) {
      return OttMerge.slots(episodes, provider, links);
    }
  }

  public Snapshot snapshot(long cowatchTitleId) {
    CowatchTitle title =
        titleRepository
            .findLive(cowatchTitleId)
            .orElseThrow(() -> CowatchException.titleNotFound(cowatchTitleId));
    return new Snapshot(
        title,
        ottTitleRepository.findAttached(cowatchTitleId),
        episodeRepository.findLiveByTitleId(cowatchTitleId),
        linkRepository.findLiveByTitleId(cowatchTitleId),
        statusRepository.findByTitleId(cowatchTitleId));
  }

  /** 작품 조회 — 등록 TMDB 식별자는 비어 있다(흐름이 채운다). */
  public CowatchTitleResult detail(long cowatchTitleId) {
    Snapshot snapshot = snapshot(cowatchTitleId);
    return assembler.assemble(
        snapshot.title(),
        snapshot.ottTitles(),
        snapshot.episodes(),
        snapshot.links(),
        snapshot.statuses());
  }

  public void requireLive(long cowatchTitleId) {
    if (titleRepository.findLive(cowatchTitleId).isEmpty()) {
      throw CowatchException.titleNotFound(cowatchTitleId);
    }
  }

  /** 같은 종류·TMDB 작품을 쓰는 지우지 않은 작품(SD-32). */
  public Optional<Long> liveIdByTmdbId(TmdbTitleKey key) {
    return titleRepository
        .findLiveByKindAndTmdbId(key.kind(), key.tmdbId())
        .map(CowatchTitle::getId);
  }

  /** (종류, TMDB 번호) → 지우지 않은 저장 작품 ID. 번호가 같아도 종류가 다르면 짝이 아니다(케이스 168). */
  public Map<TmdbTitleKey, Long> liveIdsByTmdbIds(Collection<TmdbTitleKey> keys) {
    if (keys.isEmpty()) {
      return Map.of();
    }
    Map<TmdbTitleKey, Long> saved = new HashMap<>();
    titleRepository
        .findLiveByTmdbIds(keys.stream().map(TmdbTitleKey::tmdbId).collect(Collectors.toSet()))
        .forEach(
            title ->
                saved.put(new TmdbTitleKey(title.getKind(), title.getTmdbId()), title.getId()));
    saved.keySet().retainAll(Set.copyOf(keys));
    return saved;
  }

  /** 작품의 (종류, TMDB 번호) — TMDB 배경 목록(#27)이 부를 주소를 정한다. 없거나 지운 작품은 404다. */
  public TmdbTitleKey tmdbKey(long cowatchTitleId) {
    CowatchTitle title =
        titleRepository
            .findLive(cowatchTitleId)
            .orElseThrow(() -> CowatchException.titleNotFound(cowatchTitleId));
    return new TmdbTitleKey(title.getKind(), title.getTmdbId());
  }

  /** 지우지 않은 다른 같이보기 작품이 쓰는 그 OTT 영상 코드. */
  public Set<String> videoIdsUsedByOtherTitles(
      long cowatchTitleId, Provider provider, Collection<String> videoIds) {
    if (videoIds.isEmpty()) {
      return Set.of();
    }
    return new HashSet<>(
        linkRepository.findVideoIdsUsedByOtherTitles(
            cowatchTitleId, provider, Set.copyOf(videoIds)));
  }

  /** 지우지 않은 다른 같이보기 작품이 쓰는 우리 회차 → 그 작품 ID. */
  public Map<Long, Long> episodeUsesByOtherTitles(
      long cowatchTitleId, Collection<Long> episodeIds) {
    if (episodeIds.isEmpty()) {
      return Map.of();
    }
    Map<Long, Long> uses = new HashMap<>();
    episodeRepository
        .findEpisodeUsesByOtherTitles(cowatchTitleId, Set.copyOf(episodeIds))
        .forEach(use -> uses.put(use.getEpisodeId(), use.getCowatchTitleId()));
    return uses;
  }

  /** 넷플릭스 작품명이 TMDB 작품명 한·영 어느 쪽과 정규화 뒤 같은가(SD-18). */
  public boolean sameNormalizedTitle(String netflixTitle, String titleKo, String titleEn) {
    return titleRepository.sameNormalizedTitle(netflixTitle, titleKo, titleEn);
  }

  /** TVING 작품명이 정규화 뒤 TMDB 작품명 한·영 하나로 시작하는가(SPEC-FDH-409-admin §5.6). */
  public boolean startsWithNormalizedTitle(String tvingTitle, String titleKo, String titleEn) {
    return titleRepository.startsWithNormalizedTitle(tvingTitle, titleKo, titleEn);
  }

  /** {@code cowatch_search_norm} — 검색어 정규화. */
  public String normalize(String text) {
    String normalized = titleRepository.normalize(text);
    return normalized == null ? "" : normalized;
  }

  /** 목록 한 줄과 정렬 축. */
  public record ListedTitle(CowatchTitlePageResult.Item item, Instant createdAt) {}

  /**
   * 지우지 않은 작품 전부의 목록 줄 — 개수는 한 쿼리로 모아 상태 함수로 계산한다(§3.3).
   *
   * @param normalizedQuery 정규화한 검색어. null이면 거르지 않는다
   */
  public List<ListedTitle> listAll(String normalizedQuery) {
    List<CowatchTitle> titles = titleRepository.findAllLive();
    if (normalizedQuery != null) {
      Set<Long> matching = new HashSet<>(titleRepository.findLiveIdsMatching(normalizedQuery));
      titles = titles.stream().filter(title -> matching.contains(title.getId())).toList();
    }
    if (titles.isEmpty()) {
      return List.of();
    }
    List<Long> titleIds = titles.stream().map(CowatchTitle::getId).toList();
    Map<Long, EpisodeCounts> counts = new HashMap<>();
    episodeRepository.countLiveByTitle().forEach(row -> counts.put(row.getCowatchTitleId(), row));
    Map<Long, Map<Provider, Long>> linkCounts = new HashMap<>();
    linkRepository
        .countLiveByTitleAndProvider()
        .forEach(
            row ->
                linkCounts
                    .computeIfAbsent(row.getCowatchTitleId(), key -> new EnumMap<>(Provider.class))
                    .put(row.getProvider(), row.getLinkCount()));
    Map<Long, Set<String>> foundBy = new LinkedHashMap<>();
    Map<Long, Map<Provider, Long>> titleCounts = new HashMap<>();
    ottTitleRepository
        .findAttachedByTitleIds(titleIds)
        .forEach(
            row -> {
              if (row.getProvider() == Provider.NETFLIX) {
                foundBy
                    .computeIfAbsent(row.getCowatchTitleId(), key -> new LinkedHashSet<>())
                    .add(row.getFoundBy().name());
              }
              titleCounts
                  .computeIfAbsent(row.getCowatchTitleId(), key -> new EnumMap<>(Provider.class))
                  .merge(row.getProvider(), 1L, Long::sum);
            });
    Map<Long, Map<Provider, CowatchTitleOttStatus>> statusRows = new HashMap<>();
    statusRepository
        .findByTitleIds(titleIds)
        .forEach(
            row ->
                statusRows
                    .computeIfAbsent(row.getCowatchTitleId(), key -> new EnumMap<>(Provider.class))
                    .put(row.getProvider(), row));

    List<ListedTitle> listed = new ArrayList<>(titles.size());
    for (CowatchTitle title : titles) {
      EpisodeCounts count = counts.get(title.getId());
      long episodeCount = count == null ? 0 : count.getEpisodeCount();
      long runtimeCount = count == null ? 0 : count.getRuntimeCount();
      long linkedCount = count == null ? 0 : count.getLinkedCount();
      Map<Provider, Long> titleLinks = linkCounts.getOrDefault(title.getId(), Map.of());
      Map<Provider, Long> attachedCounts = titleCounts.getOrDefault(title.getId(), Map.of());
      List<CowatchTitleResult.OttStatus> ottStatus =
          CowatchStatus.ottStatus(
              attachedCounts,
              titleLinks,
              statusRows.getOrDefault(title.getId(), Map.of()),
              episodeCount);
      listed.add(
          new ListedTitle(
              new CowatchTitlePageResult.Item(
                  title.getId(),
                  title.getTmdbId(),
                  title.getKind().name(),
                  title.getTitleKo(),
                  title.getTitleEn(),
                  CowatchStatus.of(title.hasTmdbError(), ottStatus, episodeCount, runtimeCount),
                  title.isPublished(),
                  episodeCount,
                  titleLinks.getOrDefault(Provider.NETFLIX, 0L),
                  runtimeCount,
                  title.getAnimeId() == null
                      ? null
                      : new CowatchTitlePageResult.AnimeLink(title.getAnimeId(), linkedCount),
                  title.getLastCollectedAt(),
                  title.getLastCollectedBy(),
                  title.hasTmdbError()
                      ? new CowatchTitlePageResult.LastError(
                          title.getLastErrorStage().name(),
                          title.getLastErrorCode(),
                          title.getLastErrorMessage())
                      : null,
                  List.copyOf(foundBy.getOrDefault(title.getId(), Set.of())),
                  attachedCounts.getOrDefault(Provider.NETFLIX, 0L),
                  title.isAutoRefresh(),
                  ottStatus),
              title.getCreatedAt()));
    }
    return listed;
  }
}
