package com.yris.core.users.repository;

import com.yris.core.users.entity.NicknameAiTrace;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 닉네임 AI 판정의 Langfuse 기록 ID 장부({@code nickname_ai_trace}) — 판정 직후 한 행을 넣고, 삭제 잡이 탈퇴 회원의 행을 골라 지운다.
 *
 * <p>넣기가 네이티브인 이유: 식별자(트레이스 ID)를 직접 정하는 엔티티를 {@code save}로 넣으면 Spring Data가 새 행인지 몰라 조회부터 한다. 한
 * 문장으로 끝낸다.
 */
public interface NicknameAiTraceRepository extends Repository<NicknameAiTrace, String> {

  /**
   * 기록 ID 한 행을 넣는다.
   *
   * @param traceId Langfuse 트레이스 ID — 소문자 16진 32자리(표의 CHECK가 다시 본다)
   * @param userId 판정한 회원({@code users.id})
   * @param createdAt 판정 시각
   */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO nickname_ai_trace (trace_id, user_id, created_at)
          VALUES (:traceId, :userId, :createdAt)
          """,
      nativeQuery = true)
  void insert(
      @Param("traceId") String traceId,
      @Param("userId") long userId,
      @Param("createdAt") Instant createdAt);

  /**
   * 탈퇴 회원({@code users.deleted_at IS NOT NULL})의 기록 ID를 오래된 것부터 {@code limit}개 고른다. 순서는 {@code
   * created_at, trace_id} — 같은 시각의 행도 회차마다 같은 순서로 나온다.
   */
  @Query(
      value =
          """
          SELECT t.trace_id
            FROM nickname_ai_trace t
            JOIN users u ON u.id = t.user_id
           WHERE u.deleted_at IS NOT NULL
           ORDER BY t.created_at, t.trace_id
           LIMIT :limit
          """,
      nativeQuery = true)
  List<String> findTraceIdsOfDeletedUsers(@Param("limit") int limit);

  /** 기록 ID 행을 지운다 — 없는 ID는 건너뛴다. 지운 행 수를 돌려준다. */
  @Modifying
  @Query("delete from NicknameAiTrace t where t.traceId in :traceIds")
  int deleteByTraceIds(@Param("traceIds") Collection<String> traceIds);
}
