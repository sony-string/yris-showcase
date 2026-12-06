package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.EpisodeBlockOverrideItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 회차 예외 노출 구성의 항목 접근. */
public interface EpisodeBlockOverrideItemRepository
    extends JpaRepository<EpisodeBlockOverrideItem, Long> {

  /** 그 회차 구성의 항목 전량. 이 결과가 비어 있지 않으면 그것이 그 회차 구성의 전부다 — 작품 층을 보지 않는다. */
  List<EpisodeBlockOverrideItem> findByOverrideIdOrderByDisplayOrder(long overrideId);

  /** 반영의 첫 단계. 파생 삭제가 아니라 일괄 삭제 질의인 이유는 {@code AnimeBlockLayoutItemRepository}의 같은 메서드에 적어 두었다. */
  @Modifying(flushAutomatically = true)
  @Query("delete from EpisodeBlockOverrideItem item where item.overrideId = :overrideId")
  void deleteAllByOverrideId(@Param("overrideId") long overrideId);
}
