package com.yris.core.banner.repository;

import com.yris.core.banner.entity.MainBanner;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 메인 배너 서빙 조회. 쓰기 주체는 어드민이라 쓰기 메서드를 두지 않는다. */
public interface MainBannerRepository extends Repository<MainBanner, Long> {

  /**
   * 한 칸의 게시 중 배너를 칸 순서대로.
   *
   * <p>게시 중 = {@code starts_at <= now < ends_at}(종료 없음은 {@code ends_at IS NULL}). {@code
   * COWATCH_TOP}은 시드의 시작이 2000년이고 종료가 없어 늘 걸린다.
   */
  @Query(
      """
      SELECT b
        FROM MainBannerPlacement p
        JOIN MainBanner b ON b.id = p.key.bannerId
       WHERE p.key.lang = :lang
         AND p.key.device = :device
         AND b.startsAt <= :now
         AND (b.endsAt IS NULL OR b.endsAt > :now)
       ORDER BY p.position
      """)
  List<MainBanner> findLiveInSlot(
      @Param("lang") String lang, @Param("device") String device, @Param("now") Instant now);
}
