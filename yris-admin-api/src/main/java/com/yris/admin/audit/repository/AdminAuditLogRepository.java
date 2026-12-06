package com.yris.admin.audit.repository;

import com.yris.admin.audit.entity.AdminAuditLog;
import java.time.Instant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_admin.admin_audit_log} 접근.
 *
 * <p>쓰기는 INSERT 하나다(append-only). 읽기는 도메인 이력 화면의 페이지 조회 하나 — 같이보기 변경 이력(FDH-230)이 첫 소비자다. 지우기는 보관
 * 기간이 정해진 대상 종류의 파기 하나뿐이다(회원 관리 FDH-296 LD-4).
 */
public interface AdminAuditLogRepository extends JpaRepository<AdminAuditLog, Long> {

  /** 대상 종류의 줄 한 페이지. 대상 ID·동사는 null이면 거르지 않는다. 정렬은 호출부의 {@link Pageable}이 정한다. */
  @Query(
      value =
          """
          select l from AdminAuditLog l
           where l.targetType = :targetType
             and (:targetId is null or l.targetId = :targetId)
             and (:action is null or l.action = :action)
          """,
      countQuery =
          """
          select count(l) from AdminAuditLog l
           where l.targetType = :targetType
             and (:targetId is null or l.targetId = :targetId)
             and (:action is null or l.action = :action)
          """)
  Page<AdminAuditLog> findPage(
      @Param("targetType") String targetType,
      @Param("targetId") Long targetId,
      @Param("action") String action,
      Pageable pageable);

  /**
   * 그 대상 종류에서 기록 시각이 기준보다 이른 줄을 지운다 — 보관 기간 파기 전용.
   *
   * <p>대상 종류로 먼저 가른다. 다른 종류의 줄은 보관 규칙이 없어 지우지 않는다.
   *
   * @return 지운 줄 수
   */
  @Modifying
  @Query(
      "delete from AdminAuditLog l where l.targetType = :targetType and l.createdAt < :threshold")
  int deleteByTargetTypeCreatedBefore(
      @Param("targetType") String targetType, @Param("threshold") Instant threshold);
}
