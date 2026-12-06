package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.CowatchOttTitle;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_cowatch.cowatch_ott_title} 접근 — 붙은(지우지 않은) OTT 작품을 넷플릭스 먼저, OTT 안은 붙인 순으로 읽는다
 * (SPEC-FDH-409-admin §3.3 {@code ottTitles}).
 */
public interface CowatchOttTitleRepository extends JpaRepository<CowatchOttTitle, Long> {

  @Query(
      """
      select t from CowatchOttTitle t
       where t.cowatchTitleId = :titleId and t.deletedAt is null
       order by t.provider, t.attachOrder
      """)
  List<CowatchOttTitle> findAttached(@Param("titleId") long titleId);

  @Query(
      """
      select t from CowatchOttTitle t
       where t.cowatchTitleId in :titleIds and t.deletedAt is null
       order by t.cowatchTitleId, t.provider, t.attachOrder
      """)
  List<CowatchOttTitle> findAttachedByTitleIds(@Param("titleIds") Collection<Long> titleIds);

  /** 그 OTT의 다음 붙임 순서 밑변 — 뗀 행까지 센다. */
  @Query(
      "select coalesce(max(t.attachOrder), 0) from CowatchOttTitle t"
          + " where t.cowatchTitleId = :titleId and t.provider = :provider")
  int findMaxAttachOrder(@Param("titleId") long titleId, @Param("provider") Provider provider);
}
