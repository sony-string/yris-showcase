package com.yris.admin.review.service;

import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.UnknownUseViewRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.UsageSummaryRow;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 쪽 사용처 재료의 키 색인 — 사실마다 재료 목록 전체를 훑지 않고 키로 바로 찾는다.
 *
 * <p>재료 행은 조회 결과를 감싼 프록시라 값 하나를 꺼낼 때마다 비용이 든다. 사실마다 목록 전체를 훑으면 비교가 「사실 수 × 뷰 수」가 되어, 운영 진격의 거인 첫
 * 쪽(사실 312건)에서 응답 조립이 수 초를 썼다. 여기서 행마다 값을 한 번씩만 꺼내 색인을 만들고, 사실 하나는 해시 조회와 이분 탐색 한 번으로 끝낸다.
 */
final class FactUsageIndex {

  /** 사실 하나(블록·저장 키·회차)의 사용처 요약 — 쓰임 종류는 JSON 배열 원문이다. */
  record Summary(long viewCount, int firstBoundary, String useKinds) {}

  private final Map<String, Summary> summaries;

  /** 블록 → 출처 미기록 뷰(경계·언어 쌍 중복 제거)의 경계, 오름차순. */
  private final Map<String, int[]> unknownBoundaries;

  private FactUsageIndex(Map<String, Summary> summaries, Map<String, int[]> unknownBoundaries) {
    this.summaries = summaries;
    this.unknownBoundaries = unknownBoundaries;
  }

  static FactUsageIndex of(List<UsageSummaryRow> usage, List<UnknownUseViewRow> unknown) {
    Map<String, Summary> summaries = new HashMap<>();
    for (UsageSummaryRow row : usage) {
      // 같은 키가 둘이면 앞의 행 — 종전 「처음 맞는 행」과 같다.
      summaries.putIfAbsent(
          key(row.getBlock(), row.getFoldKey(), row.getEpisodeOrdinal()),
          new Summary(row.getViewCount(), row.getFirstBoundary(), row.getUseKinds()));
    }
    Map<String, Set<String>> seen = new HashMap<>();
    Map<String, int[]> collected = new HashMap<>();
    Map<String, Integer> sizes = new HashMap<>();
    for (UnknownUseViewRow view : unknown) {
      String block = view.getViewBlockType();
      int boundary = view.getBoundaryN();
      if (!seen.computeIfAbsent(block, ignored -> new HashSet<>())
          .add(boundary + ":" + view.getLang())) {
        continue;
      }
      int size = sizes.getOrDefault(block, 0);
      int[] boundaries = collected.computeIfAbsent(block, ignored -> new int[8]);
      if (size == boundaries.length) {
        boundaries = Arrays.copyOf(boundaries, size * 2);
        collected.put(block, boundaries);
      }
      boundaries[size] = boundary;
      sizes.put(block, size + 1);
    }
    Map<String, int[]> unknownBoundaries = new HashMap<>();
    collected.forEach(
        (block, boundaries) -> {
          int[] sorted = Arrays.copyOf(boundaries, sizes.get(block));
          Arrays.sort(sorted);
          unknownBoundaries.put(block, sorted);
        });
    return new FactUsageIndex(summaries, unknownBoundaries);
  }

  /** 그 사실의 사용처 요약. 쓰인 뷰가 없으면 {@code null}이다. */
  Summary summary(String block, String foldKey, int episodeOrdinal) {
    return summaries.get(key(block, foldKey, episodeOrdinal));
  }

  /** 그 사실의 회차 이후 경계에서 같은 블록의 출처 미기록 뷰(경계·언어 쌍) 수. */
  long unknownViewCount(String block, int episodeOrdinal) {
    int[] boundaries = unknownBoundaries.get(block);
    if (boundaries == null) {
      return 0;
    }
    return boundaries.length - firstAtLeast(boundaries, episodeOrdinal);
  }

  /** 오름차순 배열에서 {@code value} 이상인 첫 자리(없으면 길이). */
  private static int firstAtLeast(int[] sorted, int value) {
    int low = 0;
    int high = sorted.length;
    while (low < high) {
      int mid = (low + high) >>> 1;
      if (sorted[mid] < value) {
        low = mid + 1;
      } else {
        high = mid;
      }
    }
    return low;
  }

  private static String key(String block, String foldKey, int episodeOrdinal) {
    return block + "\u0000" + foldKey + "\u0000" + episodeOrdinal;
  }
}
