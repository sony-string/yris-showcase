package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.MainBannerPlacement;
import com.yris.admin.crossdb.core.entity.MainBannerPlacementId;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code yris_core.main_banner_placement} 접근. 칸 순서 저장은 통째 교체다 — 벌크 삭제 뒤 새 순서로 넣는다. */
public interface MainBannerPlacementRepository
    extends JpaRepository<MainBannerPlacement, MainBannerPlacementId> {

  List<MainBannerPlacement> findByLangAndDeviceOrderByPositionAsc(String lang, String device);

  List<MainBannerPlacement> findByBannerIdIn(Collection<Long> bannerIds);

  /** 칸 맨 뒤 자리 계산용 — 빈 칸이면 0. */
  @Query(
      "select coalesce(max(p.position), 0) from MainBannerPlacement p"
          + " where p.lang = :lang and p.device = :device")
  int maxPosition(@Param("lang") String lang, @Param("device") String device);

  /**
   * 칸 하나를 비운다. 영속성 컨텍스트를 비워 같은 키로 다시 넣을 때 «이미 관리 중인 엔티티» 충돌이 나지 않게 한다 — 앞서 읽은 배치 엔티티가 남아 있으면 새 엔티티와
   * 키가 겹친다.
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from MainBannerPlacement p where p.lang = :lang and p.device = :device")
  void deleteSlot(@Param("lang") String lang, @Param("device") String device);
}
