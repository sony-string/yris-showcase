package com.yris.admin.policy.service;

import com.yris.admin.crossdb.core.entity.Policy;
import com.yris.admin.crossdb.core.entity.PolicyDocument;
import com.yris.admin.crossdb.core.entity.PolicyLanguage;
import com.yris.admin.crossdb.core.entity.PolicyVersion;
import com.yris.admin.crossdb.core.repository.PolicyDocumentRepository;
import com.yris.admin.crossdb.core.repository.PolicyRepository;
import com.yris.admin.crossdb.core.repository.PolicyVersionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code yris_core} 정책 표의 읽기 경계 — 메서드마다 읽기 전용 트랜잭션 하나다.
 *
 * <p>시행 중 판정은 core-api 와 같은 규칙이다: 시행 시각이 지난 버전 중 번호 최대(ARCH §4, FDH-28 질의). 정책당 버전이 개정마다 하나라 정책의
 * 버전을 통째로 읽어 여기서 가른다.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class PolicyCoreReader {

  private final PolicyRepository policyRepository;
  private final PolicyVersionRepository policyVersionRepository;
  private final PolicyDocumentRepository policyDocumentRepository;

  /** core 버전 한 줄 — 상태는 {@code active}로 정한다. */
  public record CoreVersion(int version, Instant publishedAt, boolean active) {}

  /** core 버전 하나와 그 한·영 본문. */
  public record CoreVersionDetail(
      int version, Instant publishedAt, boolean active, String bodyKo, String bodyEn) {}

  /**
   * 「새 버전」의 재료.
   *
   * @param nextVersion core 의 전체 최대 번호 + 1(시행 시각과 무관)
   * @param bodyKo 시행 중 버전의 한국어 본문 — 시행 중이 없으면 null
   * @param bodyEn 시행 중 버전의 영어 본문 — 시행 중이 없으면 null
   */
  public record NewVersionBasis(int nextVersion, String bodyKo, String bodyEn) {}

  public Optional<Long> policyId(String slug) {
    return policyRepository.findBySlug(slug).map(Policy::getId);
  }

  /** 그 정책의 버전 전부, 번호 내림차순. */
  public List<CoreVersion> versions(long policyId, Instant now) {
    List<PolicyVersion> versions =
        policyVersionRepository.findByPolicyIdOrderByVersionDesc(policyId);
    Integer active = activeVersion(versions, now);
    return versions.stream()
        .map(
            v ->
                new CoreVersion(
                    v.getVersion(), v.getPublishedAt(), active != null && active == v.getVersion()))
        .toList();
  }

  public boolean exists(long policyId, int version) {
    return policyVersionRepository.existsByPolicyIdAndVersion(policyId, version);
  }

  /** 그 번호의 core 버전과 본문 — 없으면 비어 있다. */
  public Optional<CoreVersionDetail> version(long policyId, int version, Instant now) {
    List<PolicyVersion> versions =
        policyVersionRepository.findByPolicyIdOrderByVersionDesc(policyId);
    Integer active = activeVersion(versions, now);
    return versions.stream()
        .filter(v -> v.getVersion() == version)
        .findFirst()
        .map(
            v -> {
              Bodies bodies = bodiesOf(v.getId());
              return new CoreVersionDetail(
                  v.getVersion(),
                  v.getPublishedAt(),
                  active != null && active == version,
                  bodies.ko(),
                  bodies.en());
            });
  }

  public NewVersionBasis newVersionBasis(long policyId, Instant now) {
    List<PolicyVersion> versions =
        policyVersionRepository.findByPolicyIdOrderByVersionDesc(policyId);
    int next = policyVersionRepository.findMaxVersion(policyId).map(max -> max + 1).orElse(1);
    Integer active = activeVersion(versions, now);
    if (active == null) {
      return new NewVersionBasis(next, null, null);
    }
    PolicyVersion source =
        versions.stream().filter(v -> v.getVersion() == active).findFirst().orElseThrow();
    Bodies bodies = bodiesOf(source.getId());
    return new NewVersionBasis(next, bodies.ko(), bodies.en());
  }

  /** 시행 중 번호 — 시행 시각이 {@code now} 이전(같음 포함)인 버전 중 최대. 없으면 null. */
  private static Integer activeVersion(List<PolicyVersion> versions, Instant now) {
    return versions.stream()
        .filter(v -> !v.getPublishedAt().isAfter(now))
        .map(PolicyVersion::getVersion)
        .max(Integer::compare)
        .orElse(null);
  }

  private Bodies bodiesOf(long policyVersionId) {
    String ko = null;
    String en = null;
    for (PolicyDocument document :
        policyDocumentRepository.findByPolicyVersionId(policyVersionId)) {
      if (document.getLanguage() == PolicyLanguage.KO) {
        ko = document.getBody();
      } else if (document.getLanguage() == PolicyLanguage.EN) {
        en = document.getBody();
      }
    }
    return new Bodies(ko, en);
  }

  private record Bodies(String ko, String en) {}
}
