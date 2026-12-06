package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.GlossaryManualTermView;
import com.yris.admin.crossdb.guidegen.entity.GlossaryManualTermViewId;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 수기 사전 뷰 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>정렬을 조회가 확정한다 — 이 뷰에는 {@code ORDER BY}가 <strong>아예 없어</strong> 걸지 않으면 같은 목록이 호출마다 다른 순서로 온다.
 *
 * <p>부재 판정을 <strong>원 표면 정확 일치</strong>로 한다. 화면이 목록 행의 값을 그대로 되돌려 보내므로 정확 일치로 닿고, 계약의 정규화 규칙을 서버가
 * 옮겨 적으면 두 벌이 되어 조용히 갈린다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface GlossaryManualTermViewRepository
    extends Repository<GlossaryManualTermView, GlossaryManualTermViewId> {

  /** 한 작품의 수기 사전 행 전량 — 최종 시각 내림차순, 동률은 정규화 표면 오름차순. */
  List<GlossaryManualTermView> findByAnimeIdOrderByUpdatedAtDescSurfaceKeyAsc(long animeId);

  /** 그 원 표면의 등재가 있는가 — 철회의 부재 판정이다. */
  boolean existsByAnimeIdAndSurfaceEn(long animeId, String surfaceEn);
}
