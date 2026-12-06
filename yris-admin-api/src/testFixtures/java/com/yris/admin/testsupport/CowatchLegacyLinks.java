package com.yris.admin.testsupport;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 옛 넷플릭스 모양으로 원문 SQL을 넣은 시험 데이터를 새 OTT 표로 옮긴다 — cowatch-api V27의 옮기기와 같은 문장이다
 * (SPEC-FDH-409-cowatch-api, LD-2).
 *
 * <p>읽기·판정은 새 표({@code cowatch_ott_title}·{@code cowatch_episode_link})만 보므로, 옛 칸에 링크를 넣는 픽스처는 넣은 뒤
 * 이것을 불러 운영 데이터가 V27을 지난 뒤와 같은 모양을 만든다. 이미 옮긴 행은 다시 넣지 않는다.
 */
public final class CowatchLegacyLinks {

  private CowatchLegacyLinks() {}

  /** 옛 넷플릭스 작품 행(ID 그대로)과 지우지 않은 회차의 옛 링크 칸을 새 표로 옮긴다. */
  public static void copyToOttTables(JdbcClient cowatchDb) {
    cowatchDb
        .sql(
            """
            INSERT INTO cowatch_ott_title
                (id, cowatch_title_id, provider, external_id, found_by, attach_order,
                 title_mismatch, leftover_video_ids, created_at, deleted_at)
            SELECT n.id, n.cowatch_title_id, 'NETFLIX', n.netflix_title_id::text, n.found_by,
                   n.attach_order, n.title_mismatch, n.leftover_video_ids::text[], n.created_at,
                   n.deleted_at
              FROM cowatch_netflix_title n
             WHERE NOT EXISTS (SELECT 1 FROM cowatch_ott_title o WHERE o.id = n.id)
             ORDER BY n.id
            """)
        .update();
    cowatchDb
        .sql(
            """
            SELECT setval(pg_get_serial_sequence('cowatch_ott_title', 'id'),
                          (SELECT coalesce(max(id), 0) + 1 FROM cowatch_ott_title), false)
            """)
        .query()
        .singleRow();
    cowatchDb
        .sql(
            """
            INSERT INTO cowatch_episode_link
                (cowatch_episode_id, provider, video_id, ott_title_ref, link_source,
                 gone_video_id, updated_at)
            SELECT e.id, 'NETFLIX', e.netflix_video_id::text, e.netflix_title_ref, e.link_source,
                   e.gone_video_id::text, e.updated_at
              FROM cowatch_episode e
             WHERE e.deleted_at IS NULL AND e.netflix_title_ref IS NOT NULL
               AND NOT EXISTS (SELECT 1 FROM cowatch_episode_link l
                                WHERE l.cowatch_episode_id = e.id AND l.provider = 'NETFLIX')
             ORDER BY e.id
            """)
        .update();
  }

  /**
   * 원문 SQL로 옛 칸·옛 표를 고친 뒤 새 표의 넷플릭스 행을 그 값으로 다시 맞춘다 — 지우지 않은 회차의 넷플릭스 링크 행을 지우고 옛 칸에서 다시 넣고, 넷플릭스
   * 작품 행의 남는 회차·지운 시각을 옛 표 값으로 덮는다. 두 곳 쓰기(LD-2) 상태와 같은 모양이 된다.
   */
  public static void resyncNetflix(JdbcClient cowatchDb) {
    copyToOttTables(cowatchDb);
    cowatchDb
        .sql(
            """
            UPDATE cowatch_ott_title o
               SET leftover_video_ids = n.leftover_video_ids::text[], deleted_at = n.deleted_at
              FROM cowatch_netflix_title n
             WHERE o.id = n.id AND o.provider = 'NETFLIX'
            """)
        .update();
    cowatchDb
        .sql(
            """
            DELETE FROM cowatch_episode_link l
             USING cowatch_episode e
             WHERE l.cowatch_episode_id = e.id AND l.provider = 'NETFLIX' AND e.deleted_at IS NULL
            """)
        .update();
    copyToOttTables(cowatchDb);
  }
}
