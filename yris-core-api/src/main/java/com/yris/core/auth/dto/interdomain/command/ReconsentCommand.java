package com.yris.core.auth.dto.interdomain.command;

import java.util.List;

/**
 * 재동의 확정 입력 (FR-16).
 *
 * @param ticket 재동의 티켓(JWE) — {@code pending_policies}는 믿지 않고 제출 시점에 재판정한다(ARCH §6 D-2)
 * @param refreshToken 동반된 기존 RT(없을 수 있다) — 있으면 {@code jti}를 블랙리스트에 등재해 살아 있는 RT 2장을 만들지 않는다
 * @param consents 제출된 개정분 동의 목록 — 프로필은 담지 않는다(ARCH §5)
 */
public record ReconsentCommand(
    String ticket, String refreshToken, List<SubmittedConsentCommand> consents) {}
