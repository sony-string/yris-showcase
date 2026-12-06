package com.yris.admin.policy.service;

import com.yris.admin.policy.entity.PolicyDraft;
import com.yris.admin.policy.exception.PolicyException;
import com.yris.admin.policy.repository.PolicyDraftRepository;
import java.time.Clock;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code yris_admin.policy_draft} 쓰기 경계 — 만들기·저장·닫기.
 *
 * <p>core 쓰기와 같은 경계에 두지 않는다(cross-database §4-4 1항). 시행의 닫기는 core 커밋 뒤에 오고, 조건부 UPDATE 라 다시 실행해도
 * 결과가 같다(§4-4 4항).
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "transactionManager")
public class PolicyDraftWriter {

  private final PolicyDraftRepository policyDraftRepository;
  private final Clock clock;

  /**
   * 작성 중 버전을 만든다.
   *
   * <p>열린 작성본을 먼저 보고 409를 낸다. 그 검사를 같이 지난 동시 요청은 부분 UNIQUE({@code uk_policy_draft_open})가 막고, 그 위반을
   * 슬러그로 바꾸는 것은 {@code PolicyService} 몫이다.
   *
   * @throws PolicyException 열린 작성본이 이미 있으면 409 {@code policy-draft-exists}
   */
  public PolicyDraft create(long policyId, int version, String bodyKo, String bodyEn) {
    policyDraftRepository
        .findOpen(policyId)
        .ifPresent(
            open -> {
              throw PolicyException.draftExists(
                  "policy %d already has an open draft v%d".formatted(policyId, open.getVersion()));
            });
    return policyDraftRepository.saveAndFlush(
        PolicyDraft.open(policyId, version, bodyKo, bodyEn, clock.instant()));
  }

  /**
   * 그 번호의 열린 작성본 본문을 통째로 바꾼다(SD-6) — 잠금 없이 나중 저장이 남는다.
   *
   * @return 저장한 작성본 id — 그 번호의 열린 작성본이 없거나 그사이 닫혔으면 비어 있다
   */
  public Optional<Long> save(long policyId, int version, String bodyKo, String bodyEn) {
    Optional<Long> draftId = openDraftId(policyId, version);
    if (draftId.isEmpty()) {
      return Optional.empty();
    }
    int updated =
        policyDraftRepository.replaceBodies(draftId.get(), bodyKo, bodyEn, clock.instant());
    return updated == 1 ? draftId : Optional.empty();
  }

  /**
   * 그 번호의 열린 작성본을 삭제 사유로 닫는다. 본문은 남는다(SD-9).
   *
   * @return 닫은 작성본 id — 그 번호의 열린 작성본이 없거나 그사이 닫혔으면 비어 있다
   */
  public Optional<Long> closeDeleted(long policyId, int version) {
    Optional<Long> draftId = openDraftId(policyId, version);
    if (draftId.isEmpty()) {
      return Optional.empty();
    }
    int closed = policyDraftRepository.closeAsDeleted(draftId.get(), clock.instant());
    return closed == 1 ? draftId : Optional.empty();
  }

  /**
   * 작성본을 시행 사유로 닫고 본문을 비운다 — core 커밋 뒤 단계다.
   *
   * <p>이미 닫혔으면 아무 일도 없다. 동시 시행의 뒤쪽이 먼저 닫았거나(케이스 27), 잔해 정리가 이미 닫은 경우다.
   */
  public void closePublished(long draftId) {
    policyDraftRepository.closeAsPublished(draftId, clock.instant());
  }

  /** 그 번호의 열린 작성본 id — 정책당 열린 작성본은 많아야 하나라 번호가 다르면 없는 것이다(LD-4). */
  private Optional<Long> openDraftId(long policyId, int version) {
    return policyDraftRepository
        .findOpen(policyId)
        .filter(draft -> draft.getVersion() == version)
        .map(PolicyDraft::getId);
  }
}
