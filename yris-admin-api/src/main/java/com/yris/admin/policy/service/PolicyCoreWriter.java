package com.yris.admin.policy.service;

import com.yris.admin.crossdb.core.entity.Policy;
import com.yris.admin.crossdb.core.entity.PolicyDocument;
import com.yris.admin.crossdb.core.entity.PolicyLanguage;
import com.yris.admin.crossdb.core.entity.PolicyVersion;
import com.yris.admin.crossdb.core.repository.PolicyDocumentRepository;
import com.yris.admin.crossdb.core.repository.PolicyRepository;
import com.yris.admin.crossdb.core.repository.PolicyVersionRepository;
import com.yris.admin.policy.entity.PolicyDraft;
import com.yris.admin.policy.exception.PolicyException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code yris_core} 정책 표의 쓰기 경계 — 정책 행 만들기와 «지금 시행»의 core 단계(SPEC §5.3 ①).
 *
 * <p><strong>admin 쓰기를 여기 두지 않는다</strong>(cross-database §4-4 1항). 시행은 core 를 먼저 커밋하고(가리켜질 쪽 먼저,
 * 2항), 작성본 닫기는 커밋 뒤 {@link PolicyDraftWriter}가 한다. 그사이 실패하면 «core 에 같은 번호가 있는데 열린 작성본»이 남고, 같은 시행을
 * 다시 누르면 여기서 그 번호를 보고 core 쓰기를 건너뛴 채 닫기만 다시 탄다(LD-2).
 *
 * <p>admin-api 에 core 본문을 고치는 경로는 없다 — 시행된 본문은 잠긴다(SD-1).
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager")
public class PolicyCoreWriter {

  private final PolicyRepository policyRepository;
  private final PolicyVersionRepository policyVersionRepository;
  private final PolicyDocumentRepository policyDocumentRepository;
  private final PolicyDraftReader policyDraftReader;
  private final Clock clock;

  /**
   * core 단계를 마친 시행의 갈래.
   *
   * <ul>
   *   <li>{@code PUBLISHED} — 버전과 본문 2행을 만들고 커밋했다. 뒤에 작성본을 닫는다.
   *   <li>{@code ALREADY_PUBLISHED} — 번호가 이미 있고 작성본이 없거나 본문이 같다. core 는 건드리지 않았다. 열린 작성본이 있으면 닫고
   *       409다.
   * </ul>
   *
   * @param draftId 닫을 작성본 — {@code ALREADY_PUBLISHED}에서 그 번호의 열린 작성본이 없으면 null
   * @param publishedAt {@code PUBLISHED}일 때 시행 시각
   * @param bodyKo {@code PUBLISHED}일 때 시행된 한국어 본문
   * @param bodyEn {@code PUBLISHED}일 때 시행된 영어 본문
   */
  public record PublishStep(
      Kind kind, Long draftId, Instant publishedAt, String bodyKo, String bodyEn) {

    public enum Kind {
      PUBLISHED,
      ALREADY_PUBLISHED
    }
  }

  /**
   * 정책 행이 없으면 만들고 그 id 를 준다 — 「새 버전」의 첫 단계(SPEC §5.3).
   *
   * <p>작성본 INSERT 가 뒤에서 실패하면 정책 행만 남는다. 아무도 가리키지 않는 행이라 다음 「새 버전」이 그대로 쓴다(SPEC §8).
   */
  public long ensurePolicy(String slug) {
    policyRepository.insertIfAbsent(slug, clock.instant());
    return policyRepository.findBySlug(slug).map(Policy::getId).orElseThrow();
  }

  /**
   * «지금 시행»의 core 단계 — 정책 행을 잠그고 그 번호가 core 에 있는지로 갈린다(LD-2, ARCH §9 ①).
   *
   * @throws PolicyException 번호가 없는데 그 번호의 열린 작성본도 없으면 404, 작성본 한·영 중 하나가 비면 409 {@code
   *     policy-body-missing}, 번호가 다른 본문으로 이미 있으면 409 {@code policy-version-conflict}. 셋 다 core 에
   *     아무것도 쓰지 않는다
   */
  public PublishStep publish(String slug, int version) {
    Policy policy =
        policyRepository.findBySlugForUpdate(slug).orElseThrow(() -> notFound(slug, version));
    long policyId = policy.getId();
    // 잠금 안에서 작성본을 읽는다(admin 읽기 전용 경계 — 쓰기 아님).
    Optional<PolicyDraft> draft =
        policyDraftReader.open(policyId).filter(open -> open.getVersion() == version);
    Optional<PolicyVersion> existing =
        policyVersionRepository.findByPolicyIdAndVersion(policyId, version);

    if (existing.isPresent()) {
      return alreadyPublished(slug, version, existing.get(), draft);
    }
    PolicyDraft source = draft.orElseThrow(() -> notFound(slug, version));
    if (source.getBodyKo() == null || source.getBodyEn() == null) {
      throw PolicyException.bodyMissing(
          "%s v%d has an empty %s body"
              .formatted(slug, version, source.getBodyKo() == null ? "ko" : "en"));
    }

    Instant now = clock.instant();
    PolicyVersion created =
        policyVersionRepository.save(PolicyVersion.publishedAt(policyId, version, now));
    policyDocumentRepository.saveAll(
        List.of(
            PolicyDocument.of(created.getId(), PolicyLanguage.KO, source.getBodyKo(), now),
            PolicyDocument.of(created.getId(), PolicyLanguage.EN, source.getBodyEn(), now)));
    return new PublishStep(
        PublishStep.Kind.PUBLISHED, source.getId(), now, source.getBodyKo(), source.getBodyEn());
  }

  /** 번호가 이미 core 에 있다 — 작성본이 없거나 본문이 같으면 닫을 대상, 다르면 충돌이다. */
  private PublishStep alreadyPublished(
      String slug, int version, PolicyVersion existing, Optional<PolicyDraft> draft) {
    if (draft.isEmpty()) {
      return new PublishStep(PublishStep.Kind.ALREADY_PUBLISHED, null, null, null, null);
    }
    String coreKo = null;
    String coreEn = null;
    for (PolicyDocument document :
        policyDocumentRepository.findByPolicyVersionId(existing.getId())) {
      if (document.getLanguage() == PolicyLanguage.KO) {
        coreKo = document.getBody();
      } else if (document.getLanguage() == PolicyLanguage.EN) {
        coreEn = document.getBody();
      }
    }
    PolicyDraft open = draft.get();
    if (Objects.equals(coreKo, open.getBodyKo()) && Objects.equals(coreEn, open.getBodyEn())) {
      return new PublishStep(PublishStep.Kind.ALREADY_PUBLISHED, open.getId(), null, null, null);
    }
    throw PolicyException.versionConflict(
        "%s v%d already exists in core with a different body".formatted(slug, version));
  }

  private static PolicyException notFound(String slug, int version) {
    return PolicyException.versionNotFound("%s v%d has no open draft".formatted(slug, version));
  }
}
