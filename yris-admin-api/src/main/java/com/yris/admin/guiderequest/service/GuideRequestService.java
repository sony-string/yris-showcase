package com.yris.admin.guiderequest.service;

import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.crossdb.core.entity.AnimePublishStatus;
import com.yris.admin.crossdb.core.repository.GuideRequestRepository;
import com.yris.admin.crossdb.core.repository.GuideRequestRepository.AnimeSummaryRow;
import com.yris.admin.crossdb.core.repository.GuideRequestRepository.RequestCountRow;
import com.yris.admin.guiderequest.dto.interdomain.query.GuideRequestListQuery;
import com.yris.admin.guiderequest.dto.interdomain.result.GuideRequestItemResult;
import com.yris.admin.guiderequest.dto.interdomain.result.GuideRequestListResult;
import com.yris.admin.guiderequest.exception.GuideRequestException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * 가이드 요청 탭 — 사용자 웹에서 들어온 요청을 작품별로 모아 보여 준다.
 *
 * <p>읽는 순서는 셋이다. 요청 표를 작품별로 한 번 묶어 세고, 요청이 있는 작품만 골라 제목·커버·첫 공개 회차를 읽고, 마지막으로 그 작품들의 게시 상한을 게시본
 * 저장소에서 읽는다. 작품 전체를 훑지 않는다.
 *
 * <p>가이드 상태는 사용자 웹이 카드에 「가이드 준비 중」을 붙이는 기준과 같다 — «게시 상한 이내에 공개된 회차가 하나라도 있는가». 게시 상한이 없거나 공개 회차가
 * 없으면 준비 중이고, 상한을 조회하지 못한 작품도 준비 중으로 둔다(목록은 그대로 나간다).
 *
 * <p>트랜잭션을 열지 않는다. 두 조회는 각자 단문이라 묶을 것이 없고, 게시본 저장소를 기다리는 동안 DB 커넥션을 쥐지 않기 위해서다.
 */
@Service
public class GuideRequestService {

  static final String STATUS_PREPARING = "preparing";
  static final String STATUS_PUBLISHED = "published";

  private final GuideRequestRepository guideRequestRepository;
  private final PublishedCeilingReader ceilingReader;
  private final AssetUrlAssembler assetUrlAssembler;

  public GuideRequestService(
      GuideRequestRepository guideRequestRepository,
      PublishedCeilingReader ceilingReader,
      AssetUrlAssembler assetUrlAssembler) {
    this.guideRequestRepository = guideRequestRepository;
    this.ceilingReader = ceilingReader;
    this.assetUrlAssembler = assetUrlAssembler;
  }

  /**
   * @throws GuideRequestException 상태 필터나 정렬 값이 어휘 밖이면 {@code invalid-query}
   */
  public GuideRequestListResult list(GuideRequestListQuery query) {
    StatusFilter statusFilter = StatusFilter.parse(query.status());
    Sort sort = Sort.parse(query.sort());

    List<RequestCountRow> counts = guideRequestRepository.countByAnime();
    if (counts.isEmpty()) {
      return new GuideRequestListResult(List.of());
    }
    List<Long> animeIds = counts.stream().map(RequestCountRow::getAnimeId).toList();
    Map<Long, AnimeSummaryRow> summaries =
        guideRequestRepository.findAnimeSummaries(animeIds, AnimePublishStatus.opened).stream()
            .collect(Collectors.toMap(AnimeSummaryRow::getAnimeId, Function.identity()));
    Map<Long, Optional<Integer>> ceilings = ceilingReader.read(animeIds);

    List<GuideRequestItemResult> items =
        counts.stream()
            .map(row -> toItem(row, summaries.get(row.getAnimeId()), ceilings))
            .filter(item -> statusFilter.accepts(item.guideStatus()))
            .sorted(sort.comparator)
            .toList();
    return new GuideRequestListResult(items);
  }

  private GuideRequestItemResult toItem(
      RequestCountRow counts, AnimeSummaryRow summary, Map<Long, Optional<Integer>> ceilings) {
    // 요청 행은 작품 삭제와 함께 지워지므로 작품 쪽 재료가 없는 경우는 두 조회 사이에 작품이 지워진 순간뿐이다.
    // 그 한 줄을 빼지 않고 제목·커버 없이 준비 중으로 둔다.
    String titleKo = summary == null ? null : blankToNull(summary.getTitleKo());
    String coverAssetUrl =
        summary == null ? null : assetUrlAssembler.absoluteOrNull(summary.getCoverAssetKey());
    Integer firstOpened = summary == null ? null : summary.getFirstOpenedAbsoluteNumber();
    Optional<Integer> ceiling = ceilings.getOrDefault(counts.getAnimeId(), Optional.empty());
    boolean viewable = ceiling.isPresent() && firstOpened != null && firstOpened <= ceiling.get();
    return new GuideRequestItemResult(
        counts.getAnimeId(),
        titleKo,
        coverAssetUrl,
        viewable ? STATUS_PUBLISHED : STATUS_PREPARING,
        counts.getTotalCount(),
        counts.getMemberCount(),
        counts.getVisitorCount(),
        counts.getLastRequestedAt());
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }

  private static boolean isAbsent(String raw) {
    return raw == null || raw.isBlank();
  }

  /** 상태 필터 — 생략하면 준비 중만이다. 요청 탭의 주 용도가 «아직 없는 가이드의 수요»라서다. */
  enum StatusFilter {
    PREPARING("preparing"),
    ALL("all");

    private final String code;

    StatusFilter(String code) {
      this.code = code;
    }

    static StatusFilter parse(String raw) {
      if (isAbsent(raw)) {
        return PREPARING;
      }
      for (StatusFilter filter : values()) {
        if (filter.code.equals(raw.trim())) {
          return filter;
        }
      }
      throw GuideRequestException.invalidQuery(
          "status must be one of [preparing, all], but was '%s'".formatted(raw));
    }

    boolean accepts(String guideStatus) {
      return this == ALL || STATUS_PREPARING.equals(guideStatus);
    }
  }

  /**
   * 정렬 — 생략하면 요청 많은 순이다.
   *
   * <p>마지막 기준으로 작품 번호 오름차순을 둔다. 같은 수·같은 시각이 겹쳐도 새로 고칠 때마다 순서가 바뀌지 않게 하려는 것이다.
   */
  enum Sort {
    COUNT(
        "count",
        Comparator.comparingLong(GuideRequestItemResult::totalCount)
            .reversed()
            .thenComparing(GuideRequestItemResult::lastRequestedAt, Comparator.reverseOrder())
            .thenComparingLong(GuideRequestItemResult::animeId)),
    RECENT(
        "recent",
        Comparator.comparing(GuideRequestItemResult::lastRequestedAt, Comparator.reverseOrder())
            .thenComparingLong(GuideRequestItemResult::animeId));

    private final String code;
    private final Comparator<GuideRequestItemResult> comparator;

    Sort(String code, Comparator<GuideRequestItemResult> comparator) {
      this.code = code;
      this.comparator = comparator;
    }

    static Sort parse(String raw) {
      if (isAbsent(raw)) {
        return COUNT;
      }
      for (Sort sort : values()) {
        if (sort.code.equals(raw.trim())) {
          return sort;
        }
      }
      throw GuideRequestException.invalidQuery(
          "sort must be one of [count, recent], but was '%s'".formatted(raw));
    }
  }
}
