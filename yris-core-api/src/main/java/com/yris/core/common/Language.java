package com.yris.core.common;

import java.util.Locale;
import java.util.Optional;

/**
 * 표시 언어 — 정책 본문 서빙(FR-17)과 동의 당시 언어 기록(FR-3 · SD-19)이 함께 쓴다.
 *
 * <p>코드 안에서는 enum, DB·API 경계에서는 문자열로 푼다(backend/conventions.md enum 표현). DB에는
 * {@code @Enumerated(STRING)}이 name()을 쓰므로 대문자(KO·EN)로, API에는 소문자(ko·en)로 나간다.
 */
public enum Language {
  KO,
  EN;

  /** API 경계에서 받은 문자열(ko·en)을 해석한다. 대상 밖 값이면 비어 있는 Optional — 판정·응답은 호출부 몫이다. */
  public static Optional<Language> from(String code) {
    if (code == null || code.isBlank()) {
      return Optional.empty();
    }
    return switch (code.toLowerCase(Locale.ROOT)) {
      case "ko" -> Optional.of(KO);
      case "en" -> Optional.of(EN);
      default -> Optional.empty();
    };
  }

  /** API 경계 표기(소문자). */
  public String code() {
    return name().toLowerCase(Locale.ROOT);
  }
}
