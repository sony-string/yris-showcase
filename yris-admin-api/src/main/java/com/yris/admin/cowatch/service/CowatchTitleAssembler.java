package com.yris.admin.cowatch.service;

import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.CowatchOttTitle;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitle;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitleOttStatus;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 엔티티 → 작품 조회 한 벌(§3.3). GET 작품 조회와 쓰기 응답의 {@code result}가 이 하나로 만들어져 모양이 갈리지 않는다.
 *
 * <p>등록 TMDB 식별자는 비워 둔다 — 커밋 뒤 흐름이 guide_gen에서 읽어 채운다(§5.4).
 */
@Component
public class CowatchTitleAssembler {

  /** 넷플릭스 먼저, OTT 안은 붙인 순. */
  private static final Comparator<CowatchOttTitle> OTT_TITLE_ORDER =
      Comparator.comparing(CowatchOttTitle::getProvider)
          .thenComparingInt(CowatchOttTitle::getAttachOrder);

  private final AssetUrlAssembler assetUrlAssembler;

  public CowatchTitleAssembler(AssetUrlAssembler assetUrlAssembler) {
    this.assetUrlAssembler = assetUrlAssembler;
  }

  /**
   * @param ottTitles 지우지 않은 OTT 작품 전부(두 OTT), 넷플릭스 먼저·붙인 순
   * @param episodes 지우지 않은 회차 전부
   * @param links 그 회차들의 링크 행(두 OTT)
   * @param statusRows 작품×OTT 상태 행(없는 OTT는 빠져도 된다)
   */
  public CowatchTitleResult assemble(
      CowatchTitle title,
      List<CowatchOttTitle> ottTitles,
      List<CowatchEpisode> episodes,
      List<CowatchEpisodeLink> links,
      List<CowatchTitleOttStatus> statusRows) {
    List<CowatchOttTitle> attached =
        ottTitles.stream()
            .filter(row -> row.getDeletedAt() == null)
            .sorted(OTT_TITLE_ORDER)
            .toList();
    Map<Long, String> externalIdByRef = new HashMap<>();
    attached.forEach(row -> externalIdByRef.put(row.getId(), row.getExternalId()));

    List<CowatchEpisode> ordered =
        episodes.stream()
            .sorted(Comparator.comparingInt(CowatchEpisode::getCumulativeNumber))
            .toList();
    Set<Long> liveEpisodeIds = new HashSet<>();
    ordered.forEach(row -> liveEpisodeIds.add(row.getId()));
    Map<Long, List<CowatchEpisodeLink>> linksByEpisode = new HashMap<>();
    links.stream()
        .filter(link -> liveEpisodeIds.contains(link.getCowatchEpisodeId()))
        .sorted(Comparator.comparing(CowatchEpisodeLink::getProvider))
        .forEach(
            link ->
                linksByEpisode
                    .computeIfAbsent(link.getCowatchEpisodeId(), key -> new ArrayList<>())
                    .add(link));

    Map<Provider, Long> titleCounts = new EnumMap<>(Provider.class);
    attached.forEach(row -> titleCounts.merge(row.getProvider(), 1L, Long::sum));
    Map<Provider, Long> linkCounts = new EnumMap<>(Provider.class);
    linksByEpisode.values().stream()
        .flatMap(List::stream)
        .filter(CowatchEpisodeLink::isLinked)
        .forEach(link -> linkCounts.merge(link.getProvider(), 1L, Long::sum));
    Map<Provider, CowatchTitleOttStatus> rows = new EnumMap<>(Provider.class);
    statusRows.forEach(row -> rows.put(row.getProvider(), row));
    List<CowatchTitleResult.OttStatus> ottStatus =
        CowatchStatus.ottStatus(titleCounts, linkCounts, rows, ordered.size());
    long runtimeCount = ordered.stream().filter(row -> row.getRuntimeSec() != null).count();

    return new CowatchTitleResult(
        title.getId(),
        title.getTmdbId(),
        title.getKind().name(),
        title.getTitleKo(),
        title.getTitleEn(),
        assetUrlAssembler.absoluteOrNull(title.getCoverAssetKey()),
        assetUrlAssembler.absoluteOrNull(title.getBannerAssetKey()),
        CowatchStatus.of(title.hasTmdbError(), ottStatus, ordered.size(), runtimeCount),
        title.isPublished(),
        title.getUpcomingSkipped(),
        title.isAutoRefresh(),
        title.getLastCollectedAt(),
        title.getLastCollectedBy(),
        title.hasTmdbError()
            ? new CowatchTitleResult.LastError(
                title.getLastErrorStage().name(),
                title.getLastErrorCode(),
                title.getLastErrorMessage(),
                title.getLastCollectedAt())
            : null,
        attached.stream()
            .filter(row -> row.getProvider() == Provider.NETFLIX)
            .map(
                row ->
                    new CowatchTitleResult.NetflixTitle(
                        row.netflixTitleId(),
                        row.getFoundBy().name(),
                        row.isTitleMismatch(),
                        row.getLeftoverVideoIds().stream().map(Long::parseLong).toList()))
            .toList(),
        attached.stream().map(CowatchTitleAssembler::ottTitle).toList(),
        ottStatus,
        title.getAnimeId() == null ? null : new CowatchTitleResult.Anime(title.getAnimeId(), null),
        title.getTmdbEpisodeGroupId() == null
            ? null
            : new CowatchTitleResult.EpisodeGroup(
                title.getTmdbEpisodeGroupId(), title.getTmdbEpisodeGroupName()),
        ordered.stream()
            .map(
                row ->
                    episode(
                        row, linksByEpisode.getOrDefault(row.getId(), List.of()), externalIdByRef))
            .toList());
  }

  private static CowatchTitleResult.OttTitle ottTitle(CowatchOttTitle row) {
    return new CowatchTitleResult.OttTitle(
        row.getProvider().name(),
        row.getExternalId(),
        row.getFoundBy().name(),
        row.getVersion() == null ? null : row.getVersion().name(),
        row.getBundleCode(),
        row.getStartCowatchEpisodeId(),
        row.isTitleMismatch(),
        row.getLeftoverVideoIds());
  }

  private static CowatchTitleResult.Episode episode(
      CowatchEpisode row, List<CowatchEpisodeLink> links, Map<Long, String> externalIdByRef) {
    CowatchEpisodeLink netflix =
        links.stream()
            .filter(link -> link.getProvider() == Provider.NETFLIX)
            .findFirst()
            .orElse(null);
    String netflixTitleId =
        netflix == null || netflix.getOttTitleRef() == null
            ? null
            : externalIdByRef.get(netflix.getOttTitleRef());
    return new CowatchTitleResult.Episode(
        row.getId(),
        row.getCumulativeNumber(),
        row.getSeasonNumber(),
        row.getEpisodeNumber(),
        row.getNumberSource().name(),
        row.getAutoSeasonNumber(),
        row.getAutoEpisodeNumber(),
        row.getTmdbSeasonNumber(),
        row.getTmdbEpisodeNumber(),
        row.isManuallyAdded(),
        row.getTitleKo(),
        row.getTitleEn(),
        row.getAirDate(),
        row.getTmdbRuntimeMin(),
        row.getRuntimeSec(),
        row.getRuntimeSource() == null ? null : row.getRuntimeSource().name(),
        netflix == null || netflix.getVideoId() == null
            ? null
            : Long.parseLong(netflix.getVideoId()),
        netflixTitleId == null ? null : Long.parseLong(netflixTitleId),
        // 사라진 회차는 링크 종류를 내보내지 않는다 — DB에는 복구용으로 남아 있다(ARCH §5.1 예시).
        netflix == null || netflix.getVideoId() == null || netflix.getLinkSource() == null
            ? null
            : netflix.getLinkSource().name(),
        netflix == null || netflix.getGoneVideoId() == null
            ? null
            : Long.parseLong(netflix.getGoneVideoId()),
        row.isTmdbMissing(),
        row.getEpisodeId(),
        links.stream().map(link -> link(link, externalIdByRef)).toList());
  }

  private static CowatchTitleResult.Link link(
      CowatchEpisodeLink link, Map<Long, String> externalIdByRef) {
    return new CowatchTitleResult.Link(
        link.getProvider().name(),
        link.getVideoId(),
        link.getOttTitleRef() == null ? null : externalIdByRef.get(link.getOttTitleRef()),
        link.getVideoId() == null || link.getLinkSource() == null
            ? null
            : link.getLinkSource().name(),
        link.getVideoId() == null ? link.getGoneVideoId() : null,
        link.getRuntimeSec());
  }

  /** 이력 {@code target_label} — 그 시점 한국어 이름, 없으면 영어, 둘 다 없으면 {@link #tmdbLabel}(§3.7). */
  public static String label(String titleKo, String titleEn, long tmdbId) {
    if (titleKo != null) {
      return titleKo;
    }
    if (titleEn != null) {
      return titleEn;
    }
    return tmdbLabel(tmdbId);
  }

  public static String label(CowatchTitle title) {
    return label(title.getTitleKo(), title.getTitleEn(), title.getTmdbId());
  }

  /** TMDB 이름이 하나도 없을 때의 이름 {@code TMDB <tmdbId>} — 이력 라벨과 후보 이름(§2)이 같은 형식을 쓴다. */
  public static String tmdbLabel(long tmdbId) {
    return "TMDB " + tmdbId;
  }

  /**
   * TVING이 작품명을 주지 않을 때 미리보기가 보이는 이름 {@code TVING <tvingTitleId>}(SPEC-FDH-409-admin §3.3). 제목 대조에는
   * 쓰지 않는다.
   */
  public static String tvingLabel(String tvingTitleId) {
    return "TVING " + tvingTitleId;
  }

  /**
   * 쿠팡플레이가 작품명을 주지 않을 때 미리보기가 보이는 이름 {@code 쿠팡플레이 <coupangPlayTitleId>}(TVING 이름과 같은 꼴). 제목 대조에는 쓰지
   * 않는다.
   */
  public static String coupangPlayLabel(String coupangPlayTitleId) {
    return "쿠팡플레이 " + coupangPlayTitleId;
  }

  /**
   * 넷플릭스가 작품명을 주지 않을 때 미리 모으기가 보이는 이름 {@code 넷플릭스 <netflixTitleId>}(§2·§3.5). 넷플릭스 제목이 아니라 ID로 만든
   * 이름이고, 제목 대조({@code titleMismatch})에는 쓰지 않는다.
   */
  public static String netflixLabel(long netflixTitleId) {
    return "넷플릭스 " + netflixTitleId;
  }
}
