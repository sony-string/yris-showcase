package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.CowatchNetflixTitle;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_cowatch.cowatch_netflix_title}(옛 표) 접근 — 붙은(지우지 않은) 작품을 붙인 순으로 읽는다.
 *
 * <p>이번 릴리스 동안 두 곳 쓰기만 한다(SPEC-FDH-409-admin §5.5, LD-2). 읽기·판정은 새 표({@code cowatch_ott_title})만
 * 본다.
 */
public interface CowatchNetflixTitleRepository extends JpaRepository<CowatchNetflixTitle, Long> {

  @Query(
      """
      select n from CowatchNetflixTitle n
       where n.cowatchTitleId = :titleId and n.deletedAt is null
       order by n.attachOrder
      """)
  List<CowatchNetflixTitle> findAttached(@Param("titleId") long titleId);

  @Query(
      """
      select n from CowatchNetflixTitle n
       where n.cowatchTitleId in :titleIds and n.deletedAt is null
       order by n.cowatchTitleId, n.attachOrder
      """)
  List<CowatchNetflixTitle> findAttachedByTitleIds(@Param("titleIds") Collection<Long> titleIds);

  /** 다음 붙임 순서의 밑변 — 뗀 행까지 센다(SD-26, 케이스 81). */
  @Query(
      "select coalesce(max(n.attachOrder), 0) from CowatchNetflixTitle n"
          + " where n.cowatchTitleId = :titleId")
  int findMaxAttachOrder(@Param("titleId") long titleId);

  /**
   * 새 넷플릭스 OTT 작품 행을 옛 표에 같은 ID로 넣는다(§5.5) — 옛 링크 칸의 FK가 같은 ID를 가리킨다. 옛 표의 ID는 늘 새 표가 정한다(IDENTITY
   * BY DEFAULT).
   */
  @Modifying(flushAutomatically = true)
  @Query(
      value =
          """
          INSERT INTO cowatch_netflix_title
              (id, cowatch_title_id, netflix_title_id, found_by, attach_order, title_mismatch,
               created_at)
          SELECT id, cowatch_title_id, CAST(external_id AS BIGINT), found_by, attach_order,
                 title_mismatch, created_at
            FROM cowatch_ott_title
           WHERE id = :id AND provider = 'NETFLIX'
          """,
      nativeQuery = true)
  int insertMirrorOf(@Param("id") long ottTitleId);
}
