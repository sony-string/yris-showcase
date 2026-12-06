package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.EventListItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** {@code yris_core.event_list_item} 접근. 저장은 통째 교체다 — 벌크 삭제 뒤 새 순서로 넣는다. */
public interface EventListItemRepository extends JpaRepository<EventListItem, Long> {

  List<EventListItem> findAllByOrderByPositionAsc();

  /**
   * 목록을 비운다. 영속성 컨텍스트를 비워 같은 키로 다시 넣을 때 «이미 관리 중인 엔티티» 충돌이 나지 않게 한다 — 앞서 읽은 카드 엔티티가 남아 있으면 새 엔티티와
   * 키가 겹친다.
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query("delete from EventListItem i")
  void deleteList();
}
