package com.yris.core.policy.dto.interdomain.result;

import java.util.List;

/**
 * 동의 버전 판정 결과 — 미달 정책 목록.
 *
 * <p>비어 있으면 동의가 최신이다. 소비자(auth)는 이 목록을 그대로 응답의 {@code pendingPolicies} 확장 속성으로 싣고, FE는 그걸로 재동의 모달을
 * 렌더한다(SPEC §3).
 */
public record ConsentEvaluationResult(List<PendingPolicy> pendingPolicies) {

  /** 미달 정책 하나 — (슬러그, 최신 버전). */
  public record PendingPolicy(String slug, int latestVersion) {}

  public static ConsentEvaluationResult satisfied() {
    return new ConsentEvaluationResult(List.of());
  }

  public boolean isSatisfied() {
    return pendingPolicies.isEmpty();
  }
}
