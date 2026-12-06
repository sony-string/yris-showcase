package com.yris.core.anime.service;

import com.yris.core.anime.dto.interdomain.query.AnimeListQuery;
import com.yris.core.anime.dto.interdomain.query.PublishedAnimeCardsQuery;
import com.yris.core.anime.dto.interdomain.query.PublishedAnimeQuery;
import com.yris.core.anime.dto.interdomain.result.AnimeCardResult;
import com.yris.core.anime.dto.interdomain.result.PublishedAnimeIdsResult;
import com.yris.core.anime.dto.interdomain.result.RecentViewResult;
import com.yris.core.anime.repository.AnimeCardRow;
import com.yris.core.anime.repository.AnimeSearchRepository;
import com.yris.core.common.Language;
import com.yris.core.common.asset.AssetUrlFactory;
import com.yris.core.guide.dto.interdomain.query.GuideViewabilityQuery;
import com.yris.core.guide.service.GuideViewabilityService;
import com.yris.core.progress.dto.interdomain.query.ReadingHistoryQuery;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult;
import com.yris.core.progress.service.ReadingHistoryService;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 작품 축 서빙 조회 — 게시분 목록·검색 매칭·카드 투영·표시 제목 해소·최근 조회 동봉·목록 순서. 쓰기 경로가 없다.
 *
 * <p>{@code recentView}의 출처는 {@code progress} 도메인이며 interdomain service 호출로 읽는다(D-16 룰 ⑤ ·
 * SPEC-FDH-27-entry §0 — 연산 신설이 아니라 FDH-104의 {@code ReadingHistoryService.find} 재사용). 이 도메인은 최근
 * 조회·진행도 어느 축에도 쓰지 않는다(SC-3).
 *
 * <p>작품별 가이드 열람 가능 여부는 {@code guide} 도메인이 판정해 준다(ARCH LD-12). <strong>이 서비스는 트랜잭션을 열지 않는다</strong>
 * — 최근 조회와 카드 조회는 각자 읽고(둘 사이에 지킬 불변식이 없다), 저장소 응답을 기다리는 동안 DB 커넥션을 쥐지 않는다.
 *
 * <p>목록의 최종 순서도 이 서비스가 정한다. 강조·가이드 준비 중 묶음은 가이드 열람 판정이 있어야 나뉘는데 그 판정이 저장소 조회가 끝난 뒤 여기서 붙기 때문이다 —
 * 저장소는 묶음 안의 순서(등급 → 표시 제목 → id)까지만 정해 내리고, 이 서비스는 그 순서를 흐트러뜨리지 않는 안정 정렬로 묶음만 앞뒤로 옮긴다.
 */
@Service
public class AnimeListService {

  private static final Logger LOG = LoggerFactory.getLogger(AnimeListService.class);

  private final AnimeSearchRepository animeSearchRepository;
  private final AssetUrlFactory assetUrlFactory;
  private final ReadingHistoryService readingHistoryService;
  private final GuideViewabilityService guideViewabilityService;

  public AnimeListService(
      AnimeSearchRepository animeSearchRepository,
      AssetUrlFactory assetUrlFactory,
      ReadingHistoryService readingHistoryService,
      GuideViewabilityService guideViewabilityService) {
    this.animeSearchRepository = animeSearchRepository;
    this.assetUrlFactory = assetUrlFactory;
    this.readingHistoryService = readingHistoryService;
    this.guideViewabilityService = guideViewabilityService;
  }

  public List<AnimeCardResult> findPublishedAnime(AnimeListQuery query) {
    Map<Long, RecentViewResult> recentViews = loadRecentViews(query.userId());
    List<AnimeCardRow> rows = animeSearchRepository.findPublishedCards(query.lang(), query.q());
    // 맵에 없는 작품은 «판정하지 못함»이라 null로 나간다 — 「없음」(false)으로 채우지 않는다(ARCH LD-12).
    Map<Long, Boolean> viewable =
        guideViewabilityService
            .find(new GuideViewabilityQuery(rows.stream().map(AnimeCardRow::animeId).toList()))
            .viewableByAnimeId();
    // 스트림 정렬은 순서가 있는 스트림에서 안정적이다 — 같은 묶음 안에서는 저장소가 정한 순서가 그대로 남는다.
    return rows.stream()
        .sorted(Comparator.comparing(row -> ListGroup.of(row, viewable.get(row.animeId()))))
        .map(
            row ->
                toResult(
                    row, query.lang(), recentViews.get(row.animeId()), viewable.get(row.animeId())))
        .toList();
  }

  /**
   * 공개 목록 카드 — 목록과 같은 질의·같은 표시 제목 규칙(결측이면 500)·같은 커버 주소다. 가이드 열람 판정과 최근 조회는 붙이지 않는다({@code
   * hasViewableGuide}·{@code recentView}가 {@code null}). 순서는 저장소 순서 그대로다.
   *
   * <p>목록 화면이 아니라 다른 화면이 작품을 목록 카드와 같은 모습으로 그릴 때(지금 많이 보는 가이드) 쓴다 — 요청마다 가이드 저장소를 부르지 않는다.
   */
  public List<AnimeCardResult> findPublishedCards(PublishedAnimeCardsQuery query) {
    return animeSearchRepository.findPublishedCards(query.lang(), null).stream()
        .map(row -> toResult(row, query.lang(), null, null))
        .toList();
  }

  /**
   * 공개 목록에 나가는 작품의 id만 — 표시 제목을 해소하지 않으므로 제목 결측으로 실패하지 않는다.
   *
   * <p>목록과 같은 질의를 탄다. 따로 쓴 질의는 목록의 게시 판정이 바뀔 때 조용히 갈라지기 때문이다. 표시 언어는 제목 칸과 순서만 가르고 작품 집합에는 닿지 않으므로
   * 어느 언어로 물어도 같은 작품이 나온다. 묶음 정렬은 하지 않는다 — 가이드 열람 판정을 부르지 않으므로 순서는 저장소 순서(한국어 제목 가나다순 → id) 그대로다.
   */
  public PublishedAnimeIdsResult findPublishedAnimeIds() {
    return new PublishedAnimeIdsResult(
        animeSearchRepository.findPublishedCards(Language.KO.code(), null).stream()
            .map(AnimeCardRow::animeId)
            .toList());
  }

  /**
   * 그 작품이 공개 목록에 나오는가 — 목록과 같은 게시 판정이다. 없는 작품도 {@code false} 다.
   *
   * <p>가이드 열람 가능 여부는 보지 않는다. 목록에 나오는 작품이면 가이드가 준비 중이어도 {@code true} 다.
   */
  public boolean isPublished(PublishedAnimeQuery query) {
    return animeSearchRepository.isPublished(query.animeId());
  }

  /**
   * 사용자의 작품별 최근 조회 축 — 익명이면 빈 맵. <strong>진행도 축은 싣지 않는다</strong>(발동 판정은 최근 조회만 — SD-7 · FR-4). 이력에만
   * 있고 목록에 없는 작품(미게시 전이 등)은 카드 조인에서 자연히 떨어진다.
   */
  private Map<Long, RecentViewResult> loadRecentViews(Long userId) {
    if (userId == null) {
      return Map.of();
    }
    return readingHistoryService.find(new ReadingHistoryQuery(userId)).items().stream()
        .filter(item -> item.recentView() != null)
        .collect(
            Collectors.toMap(
                ReadingHistoryResult.Item::animeId,
                item ->
                    new RecentViewResult(item.recentView().season(), item.recentView().episode())));
  }

  /**
   * 표시 제목 결측은 500 하드 실패다 — 반대 축 폴백·빈 문자열 대체·카드 생략 어느 것도 하지 않는다(SPEC-FDH-27-list §2). curation의 같은
   * 결측이 관측(로그+카운터) 후 degrade하는 것과 계약이 다르다 — 이 차이는 SPEC이 명시한다. {@code type} 슬러그는 신설하지 않는다 — 마지막
   * 안전망({@code UnhandledExceptionHandler})의 500으로 접힌다.
   */
  private AnimeCardResult toResult(
      AnimeCardRow row, String lang, RecentViewResult recentView, Boolean hasViewableGuide) {
    String title = row.title();
    if (title == null || title.isBlank()) {
      // 어느 작품의 어느 언어 축이 비었는지 로그 한 줄로 특정되게 구조화 필드로 싣는다.
      LOG.atError()
          .addKeyValue("animeId", row.animeId())
          .addKeyValue("lang", lang)
          .log("표시 제목 결측 — 요청 언어 번역이 비어 있다. 폴백 없이 요청을 실패시킨다");
      throw new IllegalStateException("표시 제목 결측: animeId=" + row.animeId() + ", lang=" + lang);
    }
    return new AnimeCardResult(
        row.animeId(),
        title,
        assetUrlFactory.absoluteUrl(row.coverAssetKey()),
        row.genreCode(),
        row.totalEpisodes(),
        recentView,
        hasViewableGuide,
        // 준비 중 작품에 배지를 붙이면 들어가 볼 가이드가 없는 카드를 내세우게 된다.
        Boolean.FALSE.equals(hasViewableGuide) ? null : row.listBadge());
  }

  /**
   * 목록의 묶음 — 선언 순서가 화면 순서다.
   *
   * <p>가이드 열람 판정을 하지 못한 작품({@code null})은 볼 수 있는 쪽에 둔다. 화면이 그 카드를 볼 수 있는 가이드가 있는 것으로 다루므로 순서도 같이
   * 맞춘다. 검색에서는 강조를 쓰지 않는다 — 검색 결과의 순서는 검색어에 맞는 정도가 정한다.
   */
  private enum ListGroup {
    /** 목록 경로에서 강조가 켜진 작품. NEW와 UPDATE를 가르지 않는다. */
    HIGHLIGHTED,
    VIEWABLE,
    /** 가이드 준비 중으로 판정된 작품 — 강조가 켜져 있어도 여기다. */
    PREPARING;

    static ListGroup of(AnimeCardRow row, Boolean hasViewableGuide) {
      if (Boolean.FALSE.equals(hasViewableGuide)) {
        return PREPARING;
      }
      if (!row.searched() && row.listBadge() != null) {
        return HIGHLIGHTED;
      }
      return VIEWABLE;
    }
  }
}
