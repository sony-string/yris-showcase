package com.yris.admin.activity;

import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 뷰 상태 전이 이력 원본({@code view_status_transition})에 행을 심는다 — 계약 뷰 {@code v_view_transition}이 그대로 비춘다.
 *
 * <p>표는 추가 전용이다(행 삭제·갱신을 트리거가 거부한다). 정리는 {@code TRUNCATE}로 한다 — 행 트리거는 TRUNCATE에 걸리지 않는다.
 */
final class TransitionFixtures {

  static final String PIPELINE = "pipeline";

  private TransitionFixtures() {}

  /**
   * 전이 한 줄.
   *
   * @param fromStatus 그 판의 첫 전이면 {@code null}
   * @return 계약이 매긴 전이 번호
   */
  static long insert(
      JdbcClient client,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      int version,
      String fromStatus,
      String toStatus,
      String actor,
      String cause,
      String reason,
      OffsetDateTime occurredAt) {
    return client
        .sql(
            """
            INSERT INTO view_status_transition
                   (anime_id, boundary_n, lang, block_type, version, from_status, to_status,
                    actor, cause, reason, occurred_at)
            VALUES (:animeId, :boundaryN, :lang, :blockType, :version, :fromStatus, :toStatus,
                    :actor, :cause, :reason, :occurredAt)
            RETURNING transition_id
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .param("version", version)
        .param("fromStatus", fromStatus)
        .param("toStatus", toStatus)
        .param("actor", actor)
        .param("cause", cause)
        .param("reason", reason)
        .param("occurredAt", occurredAt)
        .query(Long.class)
        .single();
  }

  /** 파이프라인 첫 물질화 전이를 {@code count}건 — 분 단위로 시각을 올려 가며 심는다(페이징 케이스의 모수). */
  static void insertMaterializations(
      JdbcClient client, long animeId, int count, OffsetDateTime from) {
    client
        .sql(
            """
            INSERT INTO view_status_transition
                   (anime_id, boundary_n, lang, block_type, version, from_status, to_status,
                    actor, cause, reason, occurred_at)
            SELECT :animeId, 1, 'ko', 'episode-summary', n, NULL, 'draft',
                   'pipeline', 'materialize', NULL, :from + (n || ' minutes')::interval
              FROM generate_series(1, :count) AS n
            """)
        .param("animeId", animeId)
        .param("count", count)
        .param("from", from)
        .update();
  }

  static void clear(JdbcClient client) {
    client.sql("TRUNCATE view_status_transition").update();
  }
}
