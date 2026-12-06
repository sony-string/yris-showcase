package com.yris.admin.review.service;

import java.util.Comparator;

/**
 * 사실 목록의 대상 순서 — 위험 있는 대상 먼저, 그다음 첫 회차·블록 순서·대표 키.
 *
 * <p>쪽 나누기의 커서가 이 순서의 한 자리다. 순서에 동률이 남으면 같은 대상이 두 쪽에 나오거나 빠지므로, 끝 축(대표 키)이 대상 하나를 유일하게 가른다 — 대상은
 * (블록, 대표 키) 쌍이라 그 넷이 같으면 같은 대상이다.
 *
 * @param riskTier 위험 있으면 0, 없으면 1
 * @param firstEpisode 대상의 첫 회차
 * @param block 블록 종류
 * @param subjectKey 대표 키
 */
record FactSubjectOrder(int riskTier, int firstEpisode, String block, String subjectKey)
    implements Comparable<FactSubjectOrder> {

  /** 정렬 — 블록은 계약 순서, 어휘 밖 블록은 뒤에 슬러그 사전순(목록 탭과 같은 순서). */
  static final Comparator<FactSubjectOrder> COMPARATOR =
      Comparator.comparingInt(FactSubjectOrder::riskTier)
          .thenComparingInt(FactSubjectOrder::firstEpisode)
          .thenComparing(FactSubjectOrder::block, BlockTypeOrder.COMPARATOR)
          .thenComparing(FactSubjectOrder::subjectKey);

  @Override
  public int compareTo(FactSubjectOrder other) {
    return COMPARATOR.compare(this, other);
  }
}
