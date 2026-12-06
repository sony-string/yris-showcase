package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.CowatchTitleOttStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_cowatch.cowatch_title_ott_status} 접근 — 쓰기는 (작품, OTT) upsert 셋뿐이다(SPEC-FDH-409-admin
 * §5.4).
 *
 * <p>쓰기 경계가 작품 행을 잠근 뒤 부르므로 같은 작품의 upsert는 차례로 돈다. 영속 컨텍스트를 거치지 않는 네이티브 문장이라, 같은 트랜잭션에서는 upsert 뒤에만
 * 엔티티를 읽는다.
 */
public interface CowatchTitleOttStatusRepository
    extends JpaRepository<CowatchTitleOttStatus, CowatchTitleOttStatus.Key> {

  @Query("select s from CowatchTitleOttStatus s where s.cowatchTitleId = :titleId")
  List<CowatchTitleOttStatus> findByTitleId(@Param("titleId") long titleId);

  @Query("select s from CowatchTitleOttStatus s where s.cowatchTitleId in :titleIds")
  List<CowatchTitleOttStatus> findByTitleIds(@Param("titleIds") Collection<Long> titleIds);

  /** 다시 수집 성공 — 오류 칸을 비우고 마지막 성공 시각을 쓴다. */
  @Modifying(flushAutomatically = true)
  @Query(
      value =
          """
          INSERT INTO cowatch_title_ott_status (cowatch_title_id, provider, last_collected_at)
          VALUES (:titleId, :provider, :at)
          ON CONFLICT (cowatch_title_id, provider) DO UPDATE
             SET last_error_stage = NULL, last_error_code = NULL, last_error_message = NULL,
                 last_error_at = NULL, last_collected_at = EXCLUDED.last_collected_at
          """,
      nativeQuery = true)
  int upsertSucceeded(
      @Param("titleId") long titleId, @Param("provider") String provider, @Param("at") Instant at);

  /** 다시 수집 실패 보고 — 오류 칸만 쓰고 마지막 성공 시각은 그대로 둔다. */
  @Modifying(flushAutomatically = true)
  @Query(
      value =
          """
          INSERT INTO cowatch_title_ott_status
              (cowatch_title_id, provider, last_error_stage, last_error_code, last_error_message,
               last_error_at)
          VALUES (:titleId, :provider, :provider, :code, :message, :at)
          ON CONFLICT (cowatch_title_id, provider) DO UPDATE
             SET last_error_stage = EXCLUDED.last_error_stage,
                 last_error_code = EXCLUDED.last_error_code,
                 last_error_message = EXCLUDED.last_error_message,
                 last_error_at = EXCLUDED.last_error_at
          """,
      nativeQuery = true)
  int upsertFailed(
      @Param("titleId") long titleId,
      @Param("provider") String provider,
      @Param("code") String code,
      @Param("message") String message,
      @Param("at") Instant at);

  /** 그 OTT 마지막 작품 떼기 — 오류 칸만 비운다. 행이 없으면 그대로다. */
  @Modifying(flushAutomatically = true)
  @Query(
      value =
          """
          UPDATE cowatch_title_ott_status
             SET last_error_stage = NULL, last_error_code = NULL, last_error_message = NULL,
                 last_error_at = NULL
           WHERE cowatch_title_id = :titleId AND provider = :provider
          """,
      nativeQuery = true)
  int clearError(@Param("titleId") long titleId, @Param("provider") String provider);
}
