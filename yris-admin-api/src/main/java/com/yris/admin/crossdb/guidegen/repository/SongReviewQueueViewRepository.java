package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.SongReviewQueueView;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 곡 검수 행 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>곡 목록 조립이 쓰는 작품 단위 전량 조회뿐이다 — 필터·정렬·쪽 나누기를 두지 않는다. 그 셋은 화면과 서버 조립이 이미 받은 배열 위에서 한다(ARCH-FDH-141
 * §6 LD-2).
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface SongReviewQueueViewRepository extends Repository<SongReviewQueueView, String> {

  /**
   * 그 작품의 곡 검수 행 전량 — 곡 자산 행과 등록 실패 항목이 함께 온다.
   *
   * @return 순서는 계약이 정하지 않는다(뷰에 ORDER BY 없음) — 정렬은 조립이 확정한다
   */
  List<SongReviewQueueView> findByAnimeId(long animeId);
}
