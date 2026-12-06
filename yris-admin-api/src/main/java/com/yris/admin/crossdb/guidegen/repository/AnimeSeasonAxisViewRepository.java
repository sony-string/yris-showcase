package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.AnimeSeasonAxisView;
import com.yris.admin.crossdb.guidegen.entity.AnimeSeasonAxisViewId;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 시즌 축 뷰 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>정렬을 호출부가 명시한다 — 계약 뷰는 순서를 약속하지 않는다(「호출부 정렬」 규율).
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface AnimeSeasonAxisViewRepository
    extends Repository<AnimeSeasonAxisView, AnimeSeasonAxisViewId> {

  /** 한 작품의 시즌 묶음 전량 — 통산 구간 시작 오름차순. 회차 축 합집합의 재료다. */
  List<AnimeSeasonAxisView> findByAnimeIdOrderByFirstOrdinalAsc(long animeId);
}
