package com.yris.admin.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.yris.admin.crossdb.core.entity.Policy;
import com.yris.admin.crossdb.core.entity.PolicyDocument;
import com.yris.admin.crossdb.core.entity.PolicyLanguage;
import com.yris.admin.crossdb.core.entity.PolicyVersion;
import com.yris.admin.crossdb.core.repository.PolicyDocumentRepository;
import com.yris.admin.crossdb.core.repository.PolicyVersionRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * core 정책 표 세 개의 매핑 왕복 — 소유 레포(core-api) 원본 스키마 위에서 저장·조회가 되는가(SPEC §4 케이스 34, cross-database §6
 * ③층).
 *
 * <p>칸 이름·형이 바뀌면 여기서 먼저 깨진다. 표 실재는 {@code CrossDatabaseWiringIT}가 본다.
 */
class PolicyCoreMappingIT extends PolicyIntegrationTest {

  @Autowired PolicyVersionRepository policyVersionRepository;
  @Autowired PolicyDocumentRepository policyDocumentRepository;

  @Autowired
  @Qualifier("coreTransactionManager")
  PlatformTransactionManager coreTransactionManager;

  @Test
  @DisplayName("케이스 34 — policy·policy_version·policy_document 를 엔티티로 넣고 다시 읽는다(lang 은 KO·EN 대문자)")
  void roundTripsPolicyEntities() {
    TransactionTemplate core = new TransactionTemplate(coreTransactionManager);
    Instant publishedAt = Instant.parse("2026-10-01T00:00:00Z");

    long versionId =
        core.execute(
            status -> {
              assertThat(policyRepository.insertIfAbsent(TERMS, NOW)).isOne();
              assertThat(policyRepository.insertIfAbsent(TERMS, NOW)).as("두 번째는 무시").isZero();
              Policy policy = policyRepository.findBySlug(TERMS).orElseThrow();
              PolicyVersion version =
                  policyVersionRepository.save(
                      PolicyVersion.publishedAt(policy.getId(), 1, publishedAt));
              policyDocumentRepository.saveAll(
                  List.of(
                      PolicyDocument.of(version.getId(), PolicyLanguage.KO, "제1조", publishedAt),
                      PolicyDocument.of(
                          version.getId(), PolicyLanguage.EN, "Article 1", publishedAt)));
              return version.getId();
            });

    assertThat(
            coreDb
                .sql("SELECT lang FROM policy_document WHERE policy_version_id = :id ORDER BY lang")
                .param("id", versionId)
                .query(String.class)
                .list())
        .containsExactly("EN", "KO");

    core.executeWithoutResult(
        status -> {
          Policy policy = policyRepository.findBySlugForUpdate(TERMS).orElseThrow();
          assertThat(policy.getCreatedAt()).isEqualTo(NOW);
          assertThat(policyVersionRepository.findMaxVersion(policy.getId())).contains(1);
          PolicyVersion version =
              policyVersionRepository.findByPolicyIdAndVersion(policy.getId(), 1).orElseThrow();
          assertThat(version.getPublishedAt()).isEqualTo(publishedAt);
          assertThat(policyDocumentRepository.findByPolicyVersionId(version.getId()))
              .extracting(PolicyDocument::getLanguage, PolicyDocument::getBody)
              .containsExactlyInAnyOrder(
                  tuple(PolicyLanguage.KO, "제1조"), tuple(PolicyLanguage.EN, "Article 1"));
        });
  }

  @Test
  @DisplayName("케이스 34 — core-api 가 SQL 로 넣은 버전(lang 대문자)도 엔티티로 읽힌다")
  void readsSqlSeededVersion() {
    long policyId = privacyV1();

    new TransactionTemplate(coreTransactionManager)
        .executeWithoutResult(
            status -> {
              PolicyVersion version =
                  policyVersionRepository.findByPolicyIdAndVersion(policyId, 1).orElseThrow();
              assertThat(policyDocumentRepository.findByPolicyVersionId(version.getId()))
                  .extracting(PolicyDocument::getLanguage)
                  .containsExactlyInAnyOrder(PolicyLanguage.KO, PolicyLanguage.EN);
            });
  }
}
