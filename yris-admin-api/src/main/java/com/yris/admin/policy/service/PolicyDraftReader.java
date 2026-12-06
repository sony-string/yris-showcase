package com.yris.admin.policy.service;

import com.yris.admin.policy.entity.PolicyDraft;
import com.yris.admin.policy.repository.PolicyDraftRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code yris_admin.policy_draft} 읽기 경계 — 메서드마다 읽기 전용 트랜잭션 하나다.
 *
 * <p>«지금 시행»이 core 잠금 안에서 열린 작성본을 읽을 때도 여기를 탄다(SPEC §5.3 — admin 읽기, 쓰기 아님). 그때 이 트랜잭션은 core 트랜잭션과
 * 따로 열리고 따로 닫힌다.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "transactionManager", readOnly = true)
public class PolicyDraftReader {

  private final PolicyDraftRepository policyDraftRepository;

  /** 그 정책의 작성 중 버전. */
  public Optional<PolicyDraft> open(long policyId) {
    return policyDraftRepository.findOpen(policyId);
  }

  /** 그 번호로 시행 닫힌 작성본 — 시행된 버전의 기록이 이 작성본 id 로 걸린다. */
  public Optional<PolicyDraft> published(long policyId, int version) {
    return policyDraftRepository.findPublished(policyId, version);
  }

  /** 그 정책의 시행 닫힌 작성본 전부. */
  public List<PolicyDraft> allPublished(long policyId) {
    return policyDraftRepository.findAllPublished(policyId);
  }
}
