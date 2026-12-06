package com.yris.core.policy.service;

import com.yris.core.policy.dto.interdomain.command.SubmitConsentsCommand;
import com.yris.core.policy.dto.interdomain.query.ConsentEvaluationQuery;
import com.yris.core.policy.dto.interdomain.query.PolicyDocumentQuery;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult.PendingPolicy;
import com.yris.core.policy.dto.interdomain.result.PolicyDocumentResult;
import com.yris.core.policy.entity.PolicyVersion;
import com.yris.core.policy.entity.UserPolicyConsent;
import com.yris.core.policy.exception.PolicyNotFoundException;
import com.yris.core.policy.repository.PolicyVersionRepository;
import com.yris.core.policy.repository.UserPolicyConsentRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 정책 문서 서빙 · 동의 버전 판정 · 동의 이력 기록 (ARCH §3 policy 도메인).
 *
 * <p>버전 판정은 <b>어느 경로도 보관분을 타지 않는다</b> — 본문 조회와 재동의 판정 모두 요청마다 같은 기준(시행 시각이 지금 이전인 버전 중 번호 최대)과 같은
 * {@link Clock}으로 DB에서 정한다(ARCH-FDH-289 SD-8). 그래서 시행 순간부터 정책 페이지와 재동의 창이 같은 버전을 본다(SD-4). 보관하는 것은
 * 정한 버전의 본문뿐이고, 그 몫은 {@link PolicyDocumentReader}다.
 */
@Service
@RequiredArgsConstructor
public class PolicyService {

  private final PolicyVersionRepository policyVersionRepository;
  private final PolicyDocumentReader policyDocumentReader;
  private final UserPolicyConsentRepository userPolicyConsentRepository;
  private final Clock clock;

  /**
   * 지금 시행 중인 버전의 본문을 준다 (FR-14 · FR-17 — 비인증 열람).
   *
   * <p>버전은 요청마다 DB에서 정하고(ARCH-FDH-289 SD-8), 본문만 {@link PolicyDocumentReader}가 (정책, 버전, 언어) 키로
   * 보관한다. 새 버전의 시행 시각이 지나면 다음 요청부터 그 버전을 준다 — 이전 버전 보관분이 남아 있어도 같다. 응답의 버전과 본문은 늘 같은 버전에서 온다.
   *
   * <p>{@code @Transactional}을 걸지 않은 것은 의도다: 보관분 적중마다 트랜잭션을 여는 낭비를 피하고, 버전 조회가 연관을 join fetch로 끌어와
   * OSIV off에서도 안전하다.
   */
  public PolicyDocumentResult findLatestDocument(PolicyDocumentQuery query) {
    PolicyVersion latestVersion =
        policyVersionRepository
            .findLatestPublishedBySlug(query.slug(), clock.instant())
            .orElseThrow(
                () ->
                    new PolicyNotFoundException(
                        "발행된 정책 문서가 없습니다: slug=%s".formatted(query.slug())));

    return policyDocumentReader.read(latestVersion, query.language());
  }

  /**
   * 사용자의 동의가 최신인지 판정한다 (FR-16 — auth가 콜백·refresh에서 호출).
   *
   * <p>판정 결과도, 사용자별 동의 여부도 캐싱하지 않는다(ARCH §7).
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public ConsentEvaluationResult evaluateConsent(ConsentEvaluationQuery query) {
    List<PolicyVersion> requiredVersions =
        policyVersionRepository.findLatestPublished(clock.instant());
    return new ConsentEvaluationResult(
        pendingOf(requiredVersions, agreedVersionIds(query.userId())));
  }

  /**
   * 제출된 동의를 <b>제출 처리 시점 기준으로 재판정</b>한 뒤 이력을 append 한다 (FR-2 · FR-16 · ARCH §6 D-2).
   *
   * <p>티켓에 담긴 미달 목록을 믿지 않는다 — 티켓 발급~제출 사이의 추가 개정을 잡기 위해서다. 미달이 남으면 <b>아무것도 기록하지 않고</b> 미달 목록을 돌려준다.
   * 그 미달을 422 {@code consent-incomplete}로 볼지 403 {@code reconsent-required}로 볼지는 호출 맥락(가입 / 재동의)이
   * 정하므로 이 서비스는 상태 코드를 고르지 않는다.
   */
  @Transactional(transactionManager = "transactionManager")
  public ConsentEvaluationResult submitConsents(SubmitConsentsCommand command) {
    Instant now = clock.instant();
    List<PolicyVersion> requiredVersions = policyVersionRepository.findLatestPublished(now);
    Set<Long> agreedVersionIds = agreedVersionIds(command.userId());

    Map<String, Integer> submitted =
        command.consents().stream()
            .collect(
                Collectors.toMap(
                    SubmitConsentsCommand.SubmittedConsent::policySlug,
                    SubmitConsentsCommand.SubmittedConsent::version,
                    (first, second) -> second));

    List<PolicyVersion> missing =
        requiredVersions.stream()
            .filter(version -> !agreedVersionIds.contains(version.getId()))
            .filter(version -> !isCovered(version, submitted))
            .toList();
    if (!missing.isEmpty()) {
      return new ConsentEvaluationResult(toPendingPolicies(missing));
    }

    List<UserPolicyConsent> appended =
        requiredVersions.stream()
            .filter(version -> !agreedVersionIds.contains(version.getId()))
            .map(version -> UserPolicyConsent.record(command.userId(), version, now))
            .toList();
    userPolicyConsentRepository.saveAll(appended);

    return ConsentEvaluationResult.satisfied();
  }

  private Set<Long> agreedVersionIds(Long userId) {
    return userPolicyConsentRepository.findAllByUserId(userId).stream()
        .map(consent -> consent.getPolicyVersion().getId())
        .collect(Collectors.toSet());
  }

  private List<PendingPolicy> pendingOf(
      List<PolicyVersion> requiredVersions, Set<Long> agreedVersionIds) {
    return toPendingPolicies(
        requiredVersions.stream()
            .filter(version -> !agreedVersionIds.contains(version.getId()))
            .toList());
  }

  private List<PendingPolicy> toPendingPolicies(List<PolicyVersion> versions) {
    return versions.stream()
        .map(version -> new PendingPolicy(version.getPolicy().getSlug(), version.getVersion()))
        .sorted(Comparator.comparing(PendingPolicy::slug))
        .toList();
  }

  private boolean isCovered(PolicyVersion version, Map<String, Integer> submitted) {
    return Objects.equals(submitted.get(version.getPolicy().getSlug()), version.getVersion());
  }
}
