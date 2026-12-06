package com.yris.admin.blocklayout.service;

import com.yris.admin.blocklayout.dto.interdomain.result.AdminEpisodePageResult;
import com.yris.admin.crossdb.core.entity.AnimeBlockLayoutItem;
import com.yris.admin.crossdb.core.entity.BlockType;
import com.yris.admin.crossdb.core.entity.EpisodeBlockOverrideItem;
import com.yris.admin.crossdb.core.repository.AnimeBlockLayoutItemRepository;
import com.yris.admin.crossdb.core.repository.AnimeBlockLayoutRepository;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeBlockOverrideItemRepository;
import com.yris.admin.crossdb.core.repository.EpisodeBlockOverrideRepository;
import com.yris.admin.crossdb.core.repository.EpisodeRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code yris_core}에서 읽는 것 전부 — 노출 구성 두 층과 회차 축.
 *
 * <p>한 클래스인 것은 <strong>트랜잭션 경계가 같기 때문</strong>이다. 여기서 나가는 읽기는 전부 {@code yris_core}의 읽기 전용 경계이며, 계약
 * 뷰(다른 논리 DB)는 {@link GeneratedBlockReader}가 따로 연다 — 두 데이터베이스를 하나의 트랜잭션으로 묶지 않는다.
 *
 * <p>트랜잭션 매니저 이름을 명시한다 — 생략하면 어드민 자기 DB 경계에 붙어 조회가 엉뚱한 데이터베이스를 본다.
 */
@Service
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class BlockLayerReader {

  private final AnimeRepository animeRepository;
  private final EpisodeRepository episodeRepository;
  private final AnimeBlockLayoutRepository animeBlockLayoutRepository;
  private final AnimeBlockLayoutItemRepository animeBlockLayoutItemRepository;
  private final EpisodeBlockOverrideRepository episodeBlockOverrideRepository;
  private final EpisodeBlockOverrideItemRepository episodeBlockOverrideItemRepository;

  public BlockLayerReader(
      AnimeRepository animeRepository,
      EpisodeRepository episodeRepository,
      AnimeBlockLayoutRepository animeBlockLayoutRepository,
      AnimeBlockLayoutItemRepository animeBlockLayoutItemRepository,
      EpisodeBlockOverrideRepository episodeBlockOverrideRepository,
      EpisodeBlockOverrideItemRepository episodeBlockOverrideItemRepository) {
    this.animeRepository = animeRepository;
    this.episodeRepository = episodeRepository;
    this.animeBlockLayoutRepository = animeBlockLayoutRepository;
    this.animeBlockLayoutItemRepository = animeBlockLayoutItemRepository;
    this.episodeBlockOverrideRepository = episodeBlockOverrideRepository;
    this.episodeBlockOverrideItemRepository = episodeBlockOverrideItemRepository;
  }

  /**
   * 그 작품이 실재하는가 — 없는 작품의 구성을 「비어 있음」으로 답하지 않기 위해 먼저 본다.
   *
   * @return 작품 행이 있으면 참. 구성이 있는가와는 다른 질문이다
   */
  public boolean animeExists(long animeId) {
    return animeRepository.existsById(animeId);
  }

  /**
   * 그 회차가 <strong>그 작품에</strong> 실재하는가.
   *
   * <p>식별자만으로 찾지 않는다 — 회차 층 경로는 작품과 회차 둘을 모두 담으므로, 회차만 보고 답하면 남의 작품의 회차를 그 작품 것인 양 읽고 쓰게 된다.
   *
   * @return 그 회차가 있고 그 작품에 속하면 참. 둘이 어긋나는 것과 아예 없는 것을 구분하지 않는다
   */
  public boolean episodeBelongsToAnime(long animeId, long episodeId) {
    return episodeRepository.existsByIdAndAnimeId(episodeId, animeId);
  }

  /**
   * 작품 기본 구성.
   *
   * @return 그 층이 내보내고 있는 것. <strong>비어 있으면</strong> 그 작품은 한 번도 반영된 적이 없다
   */
  public Optional<LayerSnapshot> findAnimeLayer(long animeId) {
    return animeBlockLayoutRepository
        .findByAnimeId(animeId)
        .map(
            layout ->
                new LayerSnapshot(
                    layout.getUpdatedAt(),
                    ordersOf(
                        animeBlockLayoutItemRepository.findByLayoutIdOrderByDisplayOrder(
                            layout.getId()),
                        AnimeBlockLayoutItem::getBlockType,
                        AnimeBlockLayoutItem::getDisplayOrder)));
  }

  /**
   * 회차 예외 구성 — 비어 있으면 그 회차는 작품 기본을 따르는 중이다.
   *
   * <p><strong>항목이 0개인 것과 구성 행이 없는 것은 다르다.</strong> 앞은 「아무 블록도 세우지 않는다」이고 뒤는 「작품 기본을 따른다」다. 그래서 이
   * 값의 있음/없음은 항목 수가 아니라 구성 행의 존재로만 갈린다.
   *
   * @return 그 회차 자신의 구성. <strong>비어 있으면</strong> 그 회차는 작품 기본을 따르는 중이다
   */
  public Optional<LayerSnapshot> findEpisodeLayer(long episodeId) {
    return episodeBlockOverrideRepository
        .findByEpisodeId(episodeId)
        .map(
            override ->
                new LayerSnapshot(
                    override.getUpdatedAt(),
                    ordersOf(
                        episodeBlockOverrideItemRepository.findByOverrideIdOrderByDisplayOrder(
                            override.getId()),
                        EpisodeBlockOverrideItem::getBlockType,
                        EpisodeBlockOverrideItem::getDisplayOrder)));
  }

  /**
   * 어드민 회차 목록 한 페이지.
   *
   * <p>통산 번호가 주어지면 그 회차가 든 페이지를 서버가 고르고 <strong>요청의 페이지 번호는 무시한다</strong> — 화면의 「회차 번호 직접 입력」은 「그
   * 회차로 가라」는 지시이지 「그 페이지로 가라」가 아니다.
   *
   * <p>그 작품(또는 그 시즌)에 없는 번호는 오류가 아니다. 빈 목록과 실제 전체 건수를 첫 페이지로 내리고, 화면이 그 건수로 페이지 번호를 다시 그린다.
   *
   * <p>번호가 1부터 빈틈없이 이어진다고 가정하지 않는다. 앞선 회차를 세면 번호가 어떻게 배치돼 있든 그 회차가 실제로 몇 번째인지가 나온다 — 중간 회차가 삽입돼 번호가
   * 밀린 작품에서도 같은 답이 된다. 그 셈과 실존 확인이 <strong>한 질의</strong>인 것은 두 값이 같은 모수를 봐야 하기 때문이다.
   *
   * @param season 시즌 필터. {@code null}이면 전 시즌이다
   * @param startAbsolute 이동할 통산 회차 번호. {@code null}이면 {@code page}를 그대로 쓴다
   * @param page 1부터 세는 페이지 번호. {@code startAbsolute}가 있으면 무시된다
   * @return 이 페이지의 행과, <strong>실제로 내려간</strong> 페이지 번호·전체 건수
   */
  public AdminEpisodePageResult listEpisodes(
      long animeId, Integer season, Integer startAbsolute, int page, int size) {
    int resolvedPage = page;
    if (startAbsolute != null) {
      EpisodeRepository.AbsolutePosition position =
          episodeRepository.findAbsolutePosition(animeId, season, startAbsolute);
      if (position.getMatchCount() == 0) {
        return new AdminEpisodePageResult(
            List.of(),
            EpisodeListQueryValidator.FIRST_PAGE,
            size,
            episodeRepository.countAdminRows(animeId, season));
      }
      resolvedPage =
          (int) (position.getPrecedingCount() / size) + EpisodeListQueryValidator.FIRST_PAGE;
    }

    Page<EpisodeRepository.AdminEpisodeRow> rows =
        episodeRepository.findAdminRows(
            animeId,
            season,
            PageRequest.of(resolvedPage - EpisodeListQueryValidator.FIRST_PAGE, size));
    return new AdminEpisodePageResult(
        rows.getContent().stream().map(BlockLayerReader::toRow).toList(),
        resolvedPage,
        size,
        rows.getTotalElements());
  }

  private static AdminEpisodePageResult.Row toRow(EpisodeRepository.AdminEpisodeRow row) {
    return new AdminEpisodePageResult.Row(
        row.getEpisodeId(),
        row.getAbsoluteNumber(),
        row.getSeasonNumber(),
        row.getEpisodeNumber(),
        row.getTitle(),
        row.getOverridden(),
        row.getPublishStatus().name());
  }

  private static <T> Map<BlockType, Integer> ordersOf(
      List<T> items, Function<T, BlockType> blockType, Function<T, Integer> displayOrder) {
    Map<BlockType, Integer> orders = new LinkedHashMap<>();
    for (T item : items) {
      orders.put(blockType.apply(item), displayOrder.apply(item));
    }
    return Map.copyOf(orders);
  }

  /**
   * 한 층이 지금 사용자에게 내보내고 있는 것 — 반영 시각과 「어느 블록이 몇 번째인가」.
   *
   * <p>고르지 않은 블록은 값이 거짓인 항목이 아니라 <strong>키가 없는 것</strong>이다. 저장 구조가 그렇게 돼 있고(행이 있다는 것 자체가 「고름」이다),
   * 조립하는 쪽도 그 모양을 그대로 읽는다.
   *
   * @param publishedAt 그 층의 마지막 반영 시각
   * @param orderByBlockType 고른 블록과 그 자리 번호
   */
  public record LayerSnapshot(Instant publishedAt, Map<BlockType, Integer> orderByBlockType) {

    /** 구성 행이 없는 층 — 아무것도 나가고 있지 않다. */
    public static LayerSnapshot empty() {
      return new LayerSnapshot(null, Map.of());
    }
  }
}
