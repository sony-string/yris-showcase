package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.SubtitleAbsenceQueueView;
import com.yris.admin.crossdb.guidegen.entity.SubtitleAbsenceQueueViewId;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 자막 부재 확인 대기 뷰 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p><strong>조건 없이 센다.</strong> 이 표면의 모수가 이미 미확정분뿐이라 확정 여부를 필터 축으로 쓰지 않는다 — 그 열은 다른 큐와 행 형태를 맞추려고
 * 실린 상수에 가깝다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface SubtitleAbsenceQueueViewRepository
    extends Repository<SubtitleAbsenceQueueView, SubtitleAbsenceQueueViewId> {

  /** 한 작품의 확인 대기 회차 수 — 차단 배너의 둘째 숫자다. */
  long countByAnimeId(long animeId);

  /** 한 작품의 확인 대기 행 전량 — 매핑이 실제로 서는지 확인하는 진입점이다. */
  List<SubtitleAbsenceQueueView> findByAnimeId(long animeId);

  /** 한 작품의 확인 대기 행 전량 — 소스·통산 회차 오름차순(「호출부 정렬」 규율). 자막 매핑 탭의 부재 의심 표시 재료다. */
  List<SubtitleAbsenceQueueView> findByAnimeIdOrderBySourceAscEpisodeOrdinalAsc(long animeId);
}
