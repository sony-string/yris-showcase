package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.PolicyVersion;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code yris_core.policy_version} 접근 — 번호 조회·최대 번호·정책별 전체. */
public interface PolicyVersionRepository extends JpaRepository<PolicyVersion, Long> {

  /** 그 정책의 버전 전부, 번호 내림차순. 시행 중 판정(시행 시각이 지난 것 중 번호 최대)은 호출부가 이 목록으로 한다. */
  List<PolicyVersion> findByPolicyIdOrderByVersionDesc(Long policyId);

  Optional<PolicyVersion> findByPolicyIdAndVersion(Long policyId, int version);

  boolean existsByPolicyIdAndVersion(Long policyId, int version);

  /**
   * 그 정책의 최대 번호 — 시행 시각과 무관한 전체 최대다(SPEC §2 새 버전). 미래 시각으로 넣은 버전도 센다: 그 번호를 새 작성본이 다시 쓰면 시행이 {@code
   * policy-version-conflict}로 막힌다.
   *
   * @return 버전이 하나도 없으면 비어 있다
   */
  @Query("select max(v.version) from PolicyVersion v where v.policyId = :policyId")
  Optional<Integer> findMaxVersion(@Param("policyId") Long policyId);
}
