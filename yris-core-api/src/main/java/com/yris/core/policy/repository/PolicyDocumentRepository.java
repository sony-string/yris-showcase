package com.yris.core.policy.repository;

import com.yris.core.common.Language;
import com.yris.core.policy.entity.PolicyDocument;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PolicyDocumentRepository extends JpaRepository<PolicyDocument, Long> {

  // 파생 쿼리로 쓰면 메서드명에 밑줄(policyVersion_Id)이 필요해 checkstyle MethodName에 걸린다 — JPQL로 명시한다.
  @Query(
      """
      select d from PolicyDocument d
       where d.policyVersion.id = :policyVersionId
         and d.language = :language
      """)
  Optional<PolicyDocument> findByVersionAndLanguage(
      @Param("policyVersionId") Long policyVersionId, @Param("language") Language language);
}
