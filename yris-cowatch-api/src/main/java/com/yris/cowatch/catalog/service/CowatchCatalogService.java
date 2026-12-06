package com.yris.cowatch.catalog.service;

import com.yris.cowatch.catalog.repository.CatalogQueryRepository;
import com.yris.cowatch.catalog.repository.CatalogQueryRepository.EpisodeRow;
import com.yris.cowatch.catalog.repository.CatalogQueryRepository.TitleDetailRow;
import com.yris.cowatch.catalog.repository.CatalogQueryRepository.TitleRow;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.EpisodeLink;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 작품 조회의 실제 구현 — {@code yris_cowatch}만 읽고 core를 부르지 않는다.
 *
 * <p>{@code stub} 프로파일에서는 뜨지 않는다. 그 프로파일의 작품 조회는 {@link
 * com.yris.cowatch.common.stub.FixedCatalogClient} 하나다 — 둘이 함께 뜨면 방·싱크에 어느 쪽이 주입될지가 빈 등록 순서에 걸린다.
 *
 * <p>캐시를 두지 않는다. 어드민이 공개를 끄거나 다시 수집하면 다음 호출부터 반영돼야 하고, 부하가 문제가 되면 그때 더한다.
 */
@Service
@Profile("!stub")
@Transactional(readOnly = true)
public class CowatchCatalogService implements CatalogClient {

  static final String URL_OK = "OK";
  static final String URL_MISSING = "MISSING";

  private final CatalogQueryRepository repository;

  public CowatchCatalogService(CatalogQueryRepository repository) {
    this.repository = repository;
  }

  /**
   * {@inheritDoc}
   *
   * <p>1보다 작은 ID는 DB를 읽지 않는다 — identity가 1부터라 그런 행은 없다.
   */
  @Override
  public Optional<SupportedTitle> findSupportedTitle(long cowatchTitleId) {
    if (cowatchTitleId < 1) {
      return Optional.empty();
    }
    return repository.findPublishedDetail(cowatchTitleId).map(CowatchCatalogService::toContract);
  }

  private static SupportedTitle toContract(TitleDetailRow row) {
    Map<Integer, List<Episode>> bySeason = new LinkedHashMap<>();
    for (EpisodeRow episode : row.episodes()) {
      bySeason
          .computeIfAbsent(episode.seasonNumber(), season -> new ArrayList<>())
          .add(toContract(episode));
    }
    List<Season> seasons =
        bySeason.entrySet().stream()
            .map(entry -> new Season(entry.getKey(), List.copyOf(entry.getValue())))
            .toList();
    TitleRow title = row.title();
    return new SupportedTitle(
        title.id(),
        title.animeId(),
        CatalogTitleNames.of(title.titleKo(), title.titleEn()),
        row.coverAssetKey(),
        row.bannerAssetKey(),
        seasons);
  }

  /** 링크 행을 {@code links}로, 넷플릭스 링크를 옛 네 칸으로(SPEC-FDH-409-cowatch-api §3.3). 링크 길이가 비면 회차 길이를 쓴다. */
  static Episode toContract(EpisodeRow row) {
    List<EpisodeLink> links =
        row.links().stream()
            .map(
                link -> {
                  OttProvider provider = OttProvider.valueOf(link.provider());
                  return new EpisodeLink(
                      provider,
                      link.videoId(),
                      provider.watchUrl(link.videoId()),
                      link.runtimeSec() != null ? link.runtimeSec() : row.runtimeSec(),
                      EpisodeLink.interval(link.openingStartSec(), link.openingEndSec()),
                      EpisodeLink.interval(link.recapStartSec(), link.recapEndSec()));
                })
            .toList();
    Optional<EpisodeLink> netflix =
        links.stream().filter(link -> link.provider() == OttProvider.NETFLIX).findFirst();
    return new Episode(
        row.id(),
        row.episodeId(),
        row.episodeNumber(),
        netflix.map(EpisodeLink::videoId).orElse(null),
        netflix.map(EpisodeLink::url).orElse(null),
        netflix.isPresent() ? URL_OK : URL_MISSING,
        row.runtimeSec(),
        links);
  }
}
