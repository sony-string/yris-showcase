package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.SourceMappingView;
import com.yris.admin.crossdb.guidegen.entity.SourceMappingViewId;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 소스 매핑 뷰 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>목록은 <strong>전량</strong>이다 — 쪽 나누기 파라미터가 없다. 붙은 것과 검수 필요를 함께 보여 주는 것이 이 표면의 존재 이유라, 서버가 갈래로 미리
 * 거르지도 않는다.
 *
 * <p>정렬을 조회가 확정한다(소스 → 소스측 키). 뷰 정의에 {@code ORDER BY}가 없어 정렬을 걸지 않으면 같은 목록이 호출마다 다른 순서로 온다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface SourceMappingViewRepository
    extends Repository<SourceMappingView, SourceMappingViewId> {

  /** 한 작품의 소스 매핑 행 전량 — 소스·소스측 키 순. */
  List<SourceMappingView> findByAnimeIdOrderBySourceAscSourceKeyAsc(long animeId);

  /**
   * 미해소 건수 — 잔량 지표가 세는 쪽이다.
   *
   * <p>행을 들어 자바에서 세지 않는다. 소스가 준 항목이 회차 수만큼 있는 표면이라, 건수 하나를 얻자고 전량을 힙에 올릴 이유가 없다.
   */
  long countByAnimeIdAndMappingState(long animeId, String mappingState);

  /**
   * 그 소스 항목이 계약 표면에 있는가 — 확정 요청의 부재 판정이다.
   *
   * <p>계약도 «큐에 없는 키»를 거부하지만 그것은 적재 시점의 거절이라 화면에는 계약 거부로 온다. 부재는 요청이 가리키는 대상이 없다는 뜻이므로 부르기 전에 제 사유로
   * 갈라 낸다.
   */
  boolean existsByAnimeIdAndSourceAndSourceKey(long animeId, String source, String sourceKey);
}
