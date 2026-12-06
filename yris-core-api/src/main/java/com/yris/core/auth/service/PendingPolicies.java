package com.yris.core.auth.service;

import com.yris.core.auth.dto.interdomain.command.SubmittedConsentCommand;
import com.yris.core.auth.exception.PendingPolicy;
import com.yris.core.policy.dto.interdomain.command.SubmitConsentsCommand;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult;
import java.util.List;

/**
 * auth ↔ policy 경계의 변환.
 *
 * <p>도메인 크로스 참조가 허용되는 자리는 service뿐이라(ArchUnit 룰 5) 두 도메인의 계약을 아는 코드는 여기 한 곳으로 모은다 — 예외·DTO가 각자 상대
 * 도메인 타입을 알기 시작하면 룰이 잡지 못하는 결합이 번진다.
 */
final class PendingPolicies {

  private PendingPolicies() {}

  static List<PendingPolicy> from(ConsentEvaluationResult evaluation) {
    return evaluation.pendingPolicies().stream()
        .map(pending -> new PendingPolicy(pending.slug(), pending.latestVersion()))
        .toList();
  }

  static List<String> slugsOf(ConsentEvaluationResult evaluation) {
    return evaluation.pendingPolicies().stream()
        .map(ConsentEvaluationResult.PendingPolicy::slug)
        .toList();
  }

  static List<SubmitConsentsCommand.SubmittedConsent> toPolicyConsents(
      List<SubmittedConsentCommand> consents) {
    return consents.stream()
        .map(
            consent ->
                new SubmitConsentsCommand.SubmittedConsent(consent.policySlug(), consent.version()))
        .toList();
  }
}
