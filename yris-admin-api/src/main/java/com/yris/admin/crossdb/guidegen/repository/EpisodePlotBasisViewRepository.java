package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.EpisodePlotBasisView;
import com.yris.admin.crossdb.guidegen.entity.EpisodePlotBasisViewId;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 회차별 줄거리 원천 뷰 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>정렬을 호출부가 명시한다 — 계약 뷰는 순서를 약속하지 않는다(「호출부 정렬」 규율). {@code JpaRepository}가 아니라 {@code Repository}
 * 마커를 상속하는 근거는 {@link RegisteredAnimeViewRepository} 참조.
 */
public interface EpisodePlotBasisViewRepository
    extends Repository<EpisodePlotBasisView, EpisodePlotBasisViewId> {

  /** 한 작품의 회차 축 전량 — 통산 회차 오름차순. 회차 목록이 그대로 그린다. */
  List<EpisodePlotBasisView> findByAnimeIdOrderByEpisodeOrdinalAsc(long animeId);
}
