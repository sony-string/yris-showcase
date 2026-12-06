package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.AnimeBlockLayoutItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 작품 기본 노출 구성의 항목 접근. */
public interface AnimeBlockLayoutItemRepository extends JpaRepository<AnimeBlockLayoutItem, Long> {

  /** 그 구성의 항목 전량 — 블록마다 따로 묻지 않는다. 정렬은 사용자에게 나가는 순서 그대로다. */
  List<AnimeBlockLayoutItem> findByLayoutIdOrderByDisplayOrder(long layoutId);

  /**
   * 반영의 첫 단계 — 그 층의 항목을 전부 지운다. 이어지는 삽입이 요청 본문을 그대로 넣는다.
   *
   * <p><strong>파생 삭제로는 성립하지 않는다.</strong> 그쪽은 삭제를 영속성 컨텍스트에 쌓아 두고 flush 시점에 내보내는데, Hibernate는 한
   * flush 안에서 <strong>삽입을 삭제보다 먼저</strong> 내보낸다. 그래서 순서를 뒤집는 반영이 옛 항목과 새 항목을 같은 문장 안에서 만나 유일 제약에
   * 걸린다 — 실제로 걸리는 것은 블록 종류 유일 제약이라 지연으로 피할 수도 없다(지연 가능한 것은 순서 제약뿐이다).
   *
   * <p>일괄 삭제 질의는 호출 즉시 실행돼 그 순서를 코드가 쥔다. 대가로 지워진 행이 영속성 컨텍스트에 관리 상태로 남을 수 있으므로, 같은 트랜잭션에서 항목을 먼저 읽어
   * 두고 지우는 흐름을 만들지 않는다.
   */
  @Modifying(flushAutomatically = true)
  @Query("delete from AnimeBlockLayoutItem item where item.layoutId = :layoutId")
  void deleteAllByLayoutId(@Param("layoutId") long layoutId);
}
