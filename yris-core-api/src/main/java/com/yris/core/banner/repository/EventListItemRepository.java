package com.yris.core.banner.repository;

import com.yris.core.banner.entity.EventListItem;
import com.yris.core.banner.entity.MainBannerKind;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 이벤트 목록 서빙 조회. 쓰기 주체는 어드민이라 쓰기 메서드를 두지 않는다. */
public interface EventListItemRepository extends Repository<EventListItem, Long> {

  /**
   * 목록 카드를 순서대로, 배너를 함께 읽어 온다(OSIV off라 지연 로딩에 기대지 않는다).
   *
   * <p>배너의 게시 기간은 보지 않는다 — 메인에서 내린 배너도 목록에서 빼기 전까지 카드로 남는다.
   */
  @Query(
      """
      SELECT i
        FROM EventListItem i
        JOIN FETCH i.banner b
       WHERE b.kind = :kind
       ORDER BY i.position
      """)
  List<EventListItem> findInOrderByBannerKind(@Param("kind") MainBannerKind kind);
}
