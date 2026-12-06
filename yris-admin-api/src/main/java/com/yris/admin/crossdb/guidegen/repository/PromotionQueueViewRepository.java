package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.PromotionQueueView;
import com.yris.admin.crossdb.guidegen.entity.PromotionQueueViewId;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 승격 대기 뷰 조회 — 게시 실행의 <strong>모수</strong>가 여기서 나온다.
 *
 * <p>대기 자격을 어드민이 판정하지 않는다. 격리·억제·철회·지나간 판이 전부 뷰 술어라(ARCH-FDH-146 §4.1) 여기 실린 행은 그대로 올리면 되는 행이고, 그것이
 * 이 표면을 쓰는 이유 전부다 — 규칙을 다시 구현하면 두 벌이 되고, 갈리는 순간 나가면 안 되는 뷰가 나간다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 물려받으면 읽기 전용 뷰에 {@code save}·{@code
 * delete}가 열린다.
 */
public interface PromotionQueueViewRepository
    extends Repository<PromotionQueueView, PromotionQueueViewId> {

  /**
   * 한 경계의 대기 아이템 전량 — <strong>언어를 가르지 않는다</strong>(SD-3).
   *
   * <p>게시 실행의 단위가 경계이기 때문이다. 한 번 누르면 그 경계의 {@code ko}·{@code en}이 함께 나가고, 그래야 게시 상한이 두 언어에서 같은 값이
   * 된다(SC-4) — 언어별로 실행하면 «한국어만 12화까지, 영어는 7화까지» 같은 상태가 만들어지고 상한 하나로는 그것을 표현할 수 없다.
   *
   * <p>정렬을 두지 않는다. 한 실행이 목록 전량을 올리므로 순서가 결과를 바꾸지 않고, 정렬 축을 두면 그것이 계약이 된다.
   *
   * <p>한 경계의 최대치는 20건이다(블록 10종 × 언어 2 — ARCH §2). 쪽을 나눌 규모가 아니다.
   */
  List<PromotionQueueView> findByAnimeIdAndBoundaryN(long animeId, int boundaryN);
}
