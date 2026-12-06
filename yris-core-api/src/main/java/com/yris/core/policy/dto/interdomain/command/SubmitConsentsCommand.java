package com.yris.core.policy.dto.interdomain.command;

import java.util.List;

/**
 * 동의 제출 — 가입 확정(FR-2)과 재동의 확정(FR-16)이 같은 입력을 쓴다.
 *
 * <p>표시 언어를 받지 않는다 — 동의 이력에 언어를 기록하지 않기 때문이다(2026-07-25 개정 — ARCH §4 ⑦).
 *
 * @param userId 동의 주체
 * @param consents 제출된 (정책 슬러그, 버전) 목록 — 제출 처리 시점에 최신 여부를 재판정한다
 */
public record SubmitConsentsCommand(Long userId, List<SubmittedConsent> consents) {

  /** 제출 항목 하나. */
  public record SubmittedConsent(String policySlug, int version) {}
}
