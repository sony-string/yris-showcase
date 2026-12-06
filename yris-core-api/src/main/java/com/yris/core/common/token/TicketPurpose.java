package com.yris.core.common.token;

import java.util.Locale;
import java.util.Optional;

/**
 * 티켓의 용도 격리 (ARCH §6 D-2).
 *
 * <p>가입 티켓으로 재동의를 확정하거나 그 반대를 할 수 없다 — 검증 지점이 기대 용도를 명시하고 불일치는 401 {@code
 * onboarding-ticket-invalid}다(케이스 20의 {@code purpose=signup}).
 */
public enum TicketPurpose {
  SIGNUP,
  RECONSENT;

  public static Optional<TicketPurpose> from(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    return switch (value.toLowerCase(Locale.ROOT)) {
      case "signup" -> Optional.of(SIGNUP);
      case "reconsent" -> Optional.of(RECONSENT);
      default -> Optional.empty();
    };
  }

  /** 클레임 표기(소문자) — ARCH §6 D-2의 클레임 값 그대로. */
  public String code() {
    return name().toLowerCase(Locale.ROOT);
  }
}
