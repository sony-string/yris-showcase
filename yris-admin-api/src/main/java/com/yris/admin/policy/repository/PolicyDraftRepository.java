package com.yris.admin.policy.repository;

import com.yris.admin.policy.entity.PolicyDraft;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_admin.policy_draft} 접근 — 열린 작성본·시행 닫힌 작성본 조회와 조건부 UPDATE 셋.
 *
 * <p>UPDATE 는 모두 {@code closed_at IS NULL} 조건을 단다. 닫힌 행은 다시 열지 않고(§5.2), 같은 닫기를 두 번 실행해도 두 번째는
 * 0행이다.
 */
public interface PolicyDraftRepository extends JpaRepository<PolicyDraft, Long> {

  /** 그 정책의 작성 중 버전 — 부분 UNIQUE({@code uk_policy_draft_open})가 많아야 1개를 지킨다. */
  @Query("select d from PolicyDraft d where d.policyId = :policyId and d.closedAt is null")
  Optional<PolicyDraft> findOpen(@Param("policyId") long policyId);

  /** 그 번호로 시행 닫힌 작성본 — {@code uk_policy_draft_published}가 번호마다 1개를 지킨다. 시행된 버전의 기록 찾기 재료다. */
  @Query(
      """
      select d from PolicyDraft d
       where d.policyId = :policyId and d.version = :version
         and d.closeReason = com.yris.admin.policy.entity.PolicyDraftCloseReason.PUBLISHED
      """)
  Optional<PolicyDraft> findPublished(
      @Param("policyId") long policyId, @Param("version") int version);

  /** 그 정책의 시행 닫힌 작성본 전부 — 목록이 번호별 기록(시행자·마지막 저장)을 찾는 재료다. */
  @Query(
      """
      select d from PolicyDraft d
       where d.policyId = :policyId
         and d.closeReason = com.yris.admin.policy.entity.PolicyDraftCloseReason.PUBLISHED
      """)
  List<PolicyDraft> findAllPublished(@Param("policyId") long policyId);

  /**
   * 열린 작성본의 두 본문을 통째로 바꾼다(SD-6). 잠금 없이 나중 저장이 남는다.
   *
   * @return 바뀐 행 수 — 0이면 그사이 닫혔다
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update PolicyDraft d
         set d.bodyKo = :bodyKo, d.bodyEn = :bodyEn, d.updatedAt = :now
       where d.id = :id and d.closedAt is null
      """)
  int replaceBodies(
      @Param("id") long id,
      @Param("bodyKo") String bodyKo,
      @Param("bodyEn") String bodyEn,
      @Param("now") Instant now);

  /**
   * 시행 사유로 닫고 본문을 비운다 — 같은 본문이 두 DB 에 남지 않는다(ARCH §4 불변식).
   *
   * @return 닫은 행 수 — 0이면 이미 닫혔다(다시 눌러도 결과가 같다)
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update PolicyDraft d
         set d.closedAt = :now,
             d.closeReason = com.yris.admin.policy.entity.PolicyDraftCloseReason.PUBLISHED,
             d.bodyKo = null, d.bodyEn = null
       where d.id = :id and d.closedAt is null
      """)
  int closeAsPublished(@Param("id") long id, @Param("now") Instant now);

  /**
   * 삭제 사유로 닫고 본문을 남긴다(SD-9).
   *
   * @return 닫은 행 수 — 0이면 그사이 닫혔다
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update PolicyDraft d
         set d.closedAt = :now,
             d.closeReason = com.yris.admin.policy.entity.PolicyDraftCloseReason.DELETED
       where d.id = :id and d.closedAt is null
      """)
  int closeAsDeleted(@Param("id") long id, @Param("now") Instant now);
}
