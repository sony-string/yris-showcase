package com.yris.admin.review.service;

import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.NameRevealHoldRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.RebuildPendingFlagRow;
import java.util.List;
import java.util.Objects;

/**
 * 블록 뷰 한 줄의 다시 만들어질 까닭과 «다시 볼 뷰» — 목록과 상세가 같은 판정을 쓴다.
 *
 * <p>다시 볼 뷰는 대표 판이 사람 수정본이고, 그 뷰가 공개 회차 기록에 잡혔거나(까닭이 공개 회차·둘 다) 잡이 그 대표 판을 붙든 채 남긴 뷰다. 사람 수정본은 잡이
 * 다시 만들어도 대표로 남으므로, 다시 만든 판을 비교해 고르는 것은 사람 몫이다. 잡이 사람 수정본 위에 새 판만 쌓으면 기록은 반영 대기에서 빠지고 «사람 확인 대기»로
 * 붙들린다 — 다시 만들어질 뷰가 아니므로 까닭은 없지만, 붙든 판이 지금 대표인 동안은 다시 볼 뷰다. 대표가 다른 판으로 옮겨 가면 꺼진다. 대표보다 새 판이 있다는
 * 것만으로는 켜지 않는다(사람 수정본 위로 판이 계속 쌓이면 끌 방법이 없다). 표시일 뿐 신호·승인 재료가 아니다.
 *
 * @param origin 다시 만들어질 까닭 — {@code fact}·{@code reveal}·{@code both}. 기록이 없으면 {@code null}
 * @param revisitView 다시 볼 뷰인가
 */
record RebuildMarks(String origin, boolean revisitView) {

  private static final String ORIGIN_REVEAL = "reveal";
  private static final String ORIGIN_BOTH = "both";

  /**
   * 다시 만들어질 뷰 기록 한 줄과 그 뷰의 붙든 기록으로 판정한다.
   *
   * @param flag 다시 만들어질 뷰 기록. 없으면 {@code null}
   * @param holds 그 뷰의 사람 확인 대기로 붙든 기록 — 붙든 대표 판마다 한 줄. 없으면 빈 목록
   */
  static RebuildMarks of(RebuildPendingFlagRow flag, List<NameRevealHoldRow> holds) {
    String origin = flag == null ? null : flag.getOrigin();
    boolean revealPending =
        flag != null
            && Boolean.TRUE.equals(flag.getAdminEdited())
            && (ORIGIN_REVEAL.equals(origin) || ORIGIN_BOTH.equals(origin));
    return new RebuildMarks(origin, revealPending || holds.stream().anyMatch(RebuildMarks::isLive));
  }

  /** 붙든 판이 지금 대표이고 사람 수정본인가 — 대표가 옮겨 간 낡은 붙듦은 다음 잡이 지우기 전까지 남아 있다. */
  private static boolean isLive(NameRevealHoldRow hold) {
    return Boolean.TRUE.equals(hold.getAdminEdited())
        && hold.getHeldVersion() != null
        && Objects.equals(hold.getHeldVersion(), hold.getActiveVersion());
  }
}
