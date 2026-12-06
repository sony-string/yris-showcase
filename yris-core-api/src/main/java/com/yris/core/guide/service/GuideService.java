package com.yris.core.guide.service;

import com.yris.core.common.asset.AssetUrlFactory;
import com.yris.core.guide.dto.interdomain.query.GuideViewQuery;
import com.yris.core.guide.dto.interdomain.result.EpisodeLinkResult;
import com.yris.core.guide.dto.interdomain.result.EpisodePointResult;
import com.yris.core.guide.dto.interdomain.result.GuideAnimeResult;
import com.yris.core.guide.dto.interdomain.result.GuideBlockResult;
import com.yris.core.guide.dto.interdomain.result.GuideEpisodeResult;
import com.yris.core.guide.dto.interdomain.result.GuideViewResult;
import com.yris.core.guide.exception.GuideNotFoundException;
import com.yris.core.guide.exception.GuideNotFoundReason;
import com.yris.core.guide.repository.ExposureRepository;
import com.yris.core.guide.repository.GuideCatalogRepository;
import com.yris.core.guide.repository.GuideCatalogRepository.AnimeMetaRow;
import com.yris.core.guide.repository.GuideCatalogRepository.EpisodeAxisRow;
import com.yris.core.guide.repository.GuideViewRepository;
import com.yris.core.guide.repository.GuideViewRepository.PublishedBlock;
import com.yris.core.progress.dto.interdomain.command.RecentViewRecordCommand;
import com.yris.core.progress.service.RecentViewService;
import com.yris.core.trending.dto.interdomain.command.GuideViewTallyCommand;
import com.yris.core.trending.service.GuideViewTallyService;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 가이드 조회 합성 (SPEC-FDH-7-serving §2).
 *
 * <p><b>게이팅 판정·fold·payload 재조립이 없다</b> — 게이팅은 생성·게시 시점에 끝났고(D-17) 조회는 게시본 키 조회뿐이다(D-20 · LD-7). 이
 * 클래스에 진행도 조회나 회차 비교가 나타나면 그 자체가 위반이다(ArchUnit + 케이스 10·11). payload에서 값이 바뀌어 나가는 곳은 인물 관계도의 이미지 키
 * 하나다({@link CharacterImageUrlResolver} — 키를 주소로 바꿀 뿐 구조는 그대로다).
 *
 * <p><b>노출 구성 필터는 게이팅과 다른 축이다</b>(SPEC-FDH-145-serving §5). 게이팅은 「고른 회차를 넘는 정보가 새지 않게」이고 그 강제 지점은
 * 게시 시점 하나로 이미 정해져 있다. 노출 구성은 「만들어진 블록 중 무엇을 세울지」를 어드민이 고른 것이라 사용자·진행도를 보지 않고, 블록을 <b>빼기만</b> 하므로
 * 어긋나더라도 덜 보이는 쪽으로만 어긋난다.
 *
 * <p>호출 형태: 작품 메타 GetItem(DynamoDB)은 PG 조회와 <b>병렬</b>로 시작하고, 뷰 Query는 통산 N 확정 후 실행한다(ARCH §7 — 직렬
 * 3홉 금지). PG 읽기는 JdbcTemplate 단건 조회들이라 트랜잭션을 열지 않는다 — DynamoDB 대기 동안 커넥션을 잡아 둘 이유가 없다.
 *
 * <p>404는 다섯 사유 전부 {@link GuideNotFoundException} <b>한 곳</b>에서 나간다(§3.3 마스킹) — 실제 사유는 여기 로그에만 남는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GuideService {

  private final GuideCatalogRepository catalogRepository;
  private final EpisodeAxisResolver episodeAxisResolver;
  private final GuideViewRepository viewRepository;
  private final AssetUrlFactory assetUrlFactory;
  private final RecentViewService recentViewService;
  private final GuideViewTallyService guideViewTallyService;
  private final ExposureRepository exposureRepository;
  private final CharacterImageUrlResolver characterImageUrlResolver;
  private final MeterRegistry meterRegistry;

  public GuideViewResult load(GuideViewQuery query) {
    // 작품 메타(게시 상한)는 회차 해석과 무관하다 — PG보다 먼저 출발시킨다.
    CompletableFuture<Optional<Integer>> ceilingFuture =
        viewRepository.findPublishedCeiling(query.animeId());

    AnimeMetaRow anime =
        catalogRepository
            .findAnime(query.animeId(), query.lang())
            .orElseThrow(() -> masked(GuideNotFoundReason.ANIME_NOT_FOUND, query));
    if (closed(anime.publishStatus())) {
      throw masked(GuideNotFoundReason.ANIME_CLOSED, query);
    }

    EpisodeAxisRow episode =
        episodeAxisResolver
            .resolve(query.animeId(), query.season(), query.episode(), query.lang())
            .orElseThrow(() -> masked(GuideNotFoundReason.EPISODE_NOT_FOUND, query));
    if (closed(episode.episodeStatus())) {
      throw masked(GuideNotFoundReason.EPISODE_CLOSED, query);
    }

    // 통산 N이 확정됐다 — 뷰 Query 출발(메타 future와 병행).
    CompletableFuture<List<PublishedBlock>> blocksFuture =
        viewRepository.findBlocks(query.animeId(), query.lang(), episode.absoluteNumber());

    // 노출 구성은 게시본을 기다리는 동안 읽는다 — 회차 축이 확정된 뒤라야 회차 층을 볼 수 있다.
    Optional<List<String>> exposure = resolveExposure(query.animeId(), episode.episodeId());

    int ceiling =
        ceilingFuture.join().orElseThrow(() -> masked(GuideNotFoundReason.NEVER_PUBLISHED, query));

    GuideViewResult result =
        new GuideViewResult(
            new GuideAnimeResult(
                anime.animeId(),
                anime.title(),
                assetUrlFactory.absoluteUrl(anime.coverAssetKey()),
                anime.totalEpisodes(),
                anime.genreCode()),
            new GuideEpisodeResult(
                query.season(),
                query.episode(),
                episode.title(),
                link(query, episode.absoluteNumber() - 1),
                link(query, episode.absoluteNumber() + 1)),
            ceilingTuple(query, ceiling),
            applyExposure(exposure, blocksFuture.join(), query));

    // 응답 조립 완료 후에만 부수효과 — best-effort는 피호출자 계약이라 그냥 부른다(ARCH-FDH-28 §5).
    // 넘기는 값은 조회 과정에서 이미 해석된 episode_id다(§6 D-7 — 튜플 재전달·재해석 금지).
    if (query.userId() != null) {
      recentViewService.record(new RecentViewRecordCommand(query.userId(), episode.episodeId()));
    }
    // 조회 집계는 블록이 있는 정상 조회만 센다(SPEC-FDH-401 §3) — 아직 없음(빈 blocks)은 보는 사람이 읽은 가이드가 없다.
    // best-effort는 피호출자 계약이다(최근 조회와 같다).
    if (!result.blocks().isEmpty() && (query.userId() != null || query.visitorId() != null)) {
      guideViewTallyService.record(
          new GuideViewTallyCommand(
              query.animeId(), query.userId(), query.userId() != null ? null : query.visitorId()));
    }
    return result;
  }

  /**
   * 이 회차에 적용할 구성을 고른다 — 회차 층이 있으면 그것이 전부이고, 없을 때만 작품 층이다(D-15).
   *
   * <p>두 층을 합치지 않는다. 그래서 «회차 구성이 작품 구성의 부분집합일 것»이라는 가정이 어디에도 없다.
   *
   * <p><strong>항목 목록이 비었다고 작품 층으로 내려가지 않는다.</strong> 항목 0개인 회차 구성은 「이 회차엔 아무 블록도 세우지 않는다」이고, 그때 작품
   * 층을 읽으면 어드민이 내리기로 한 블록이 되살아난다. 갈림의 기준은 항목 수가 아니라 구성 행의 존재다.
   *
   * @return 적용할 자리 순 블록 종류. <strong>빈 Optional</strong>이면 이 작품·회차에 반영된 구성이 하나도 없다는 뜻이고, 값이 있는 빈
   *     목록이면 「구성은 있는데 세울 블록이 없다」는 뜻이다 — 사용자 응답은 같지만 관측이 갈린다
   */
  private Optional<List<String>> resolveExposure(long animeId, long episodeId) {
    List<String> episodeLayer = exposureRepository.findEpisodeLayer(episodeId);
    if (!episodeLayer.isEmpty() || exposureRepository.existsEpisodeLayer(episodeId)) {
      return Optional.of(episodeLayer);
    }
    List<String> animeLayer = exposureRepository.findAnimeLayer(animeId);
    return animeLayer.isEmpty() ? Optional.empty() : Optional.of(animeLayer);
  }

  /**
   * 게시본을 구성대로 거르고 구성이 정한 순서로 세운다.
   *
   * <p>구성을 바깥 루프로 도는 것이 곧 정렬이다 — 별도 정렬 단계가 없다. 구성에는 있는데 게시본에 없는 블록은 조용히 빠진다(아직 안 만들어졌거나 그 경계에 없는
   * 블록이고, 사용자에게는 오류가 아니라 «없음»이다).
   *
   * <p>구성 자체가 없으면 게시본이 있어도 빈 배열이 나간다. 그 상태는 어드민의 구성 단계 누락이라 관측점을 하나 남긴다.
   */
  private List<GuideBlockResult> applyExposure(
      Optional<List<String>> exposure, List<PublishedBlock> published, GuideViewQuery query) {
    if (exposure.isEmpty()) {
      if (!published.isEmpty()) {
        log.error(
            "노출 구성 없음 — 게시본이 있는데 빈 가이드가 나갔습니다: animeId={}, season={}, episode={}, 게시본 블록 수={}",
            query.animeId(),
            query.season(),
            query.episode(),
            published.size());
        GuideExposureSignal.increment(
            meterRegistry, query.animeId(), query.season(), query.episode());
      }
      return List.of();
    }
    return exposure.get().stream()
        .flatMap(blockType -> published.stream().filter(block -> blockType.equals(block.type())))
        .map(
            block ->
                new GuideBlockResult(
                    block.type(),
                    characterImageUrlResolver.resolveView(block.type(), block.view()),
                    characterImageUrlResolver.resolveFillerOverlay(
                        block.type(), block.fillerOverlay())))
        .toList();
  }

  private EpisodeLinkResult link(GuideViewQuery query, int absoluteNumber) {
    return episodeAxisResolver
        .toTuple(query.animeId(), absoluteNumber, query.lang())
        .map(row -> new EpisodeLinkResult(row.seasonNumber(), row.episodeNumber(), row.title()))
        .orElse(null);
  }

  private EpisodePointResult ceilingTuple(GuideViewQuery query, int ceiling) {
    return episodeAxisResolver
        .toTuple(query.animeId(), ceiling, query.lang())
        .map(row -> new EpisodePointResult(row.seasonNumber(), row.episodeNumber()))
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "게시 상한이 회차 축 밖입니다(게시본·축 불일치): animeId=%d, ceiling=%d"
                        .formatted(query.animeId(), ceiling)));
  }

  private static boolean closed(String publishStatus) {
    // 화이트리스트 판정(D-15 6항) — opened만 노출이고 그 밖의 모든 값은 비노출이다.
    return !"opened".equals(publishStatus);
  }

  private GuideNotFoundException masked(GuideNotFoundReason reason, GuideViewQuery query) {
    log.info(
        "가이드 404 마스킹: reason={}, animeId={}, season={}, episode={}, lang={}",
        reason,
        query.animeId(),
        query.season(),
        query.episode(),
        query.lang());
    return new GuideNotFoundException();
  }
}
