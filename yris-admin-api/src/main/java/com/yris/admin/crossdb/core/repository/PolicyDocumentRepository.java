package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.PolicyDocument;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code yris_core.policy_document} 접근 — 버전 하나의 한·영 본문. */
public interface PolicyDocumentRepository extends JpaRepository<PolicyDocument, Long> {

  List<PolicyDocument> findByPolicyVersionId(Long policyVersionId);
}
