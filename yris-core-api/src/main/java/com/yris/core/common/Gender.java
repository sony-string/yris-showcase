package com.yris.core.common;

import java.util.Locale;
import java.util.Optional;

/**
 * 프로필 성별 — 내부 지표 수집 항목(선택 — ARCH §6 D-11 · FR-18).
 *
 * <p>{@code common}에 있는 이유는 도메인 경계를 넘기 때문이다: 가입 제출은 {@code auth}가 받고 저장은 {@code users}가 한다. 도메인 루트에
 * 두면 두 도메인이 서로의 타입을 참조하게 되어 크로스 참조 룰(ArchUnit 룰 5)에 걸린다 — {@link Language}·{@link AuthProvider}가 여기
 * 있는 이유와 같다.
 *
 * <p><b>값 집합은 구현 확정분</b>이다 — PRD·ARCH·SPEC이 성별 옵션을 열거하지 않아(수집 목적만 "내부 지표·선택"으로 규정) 최소 집합으로 잡았다. FE
 * 선택지와 어긋나면 여기가 정본이 아니라 문서를 먼저 고친다.
 *
 * <p>와이어 표기는 <b>대문자</b>(SPEC §3 예시 {@code "gender": "MALE"}) — 소문자를 쓰는 {@link Language}와 다르다.
 */
public enum Gender {
  MALE,
  FEMALE,
  OTHER;

  /** API 경계에서 받은 문자열을 해석한다. 대상 밖 값이면 비어 있는 Optional — 400 판정은 호출부 몫이다. */
  public static Optional<Gender> from(String code) {
    if (code == null || code.isBlank()) {
      return Optional.empty();
    }
    return switch (code.toUpperCase(Locale.ROOT)) {
      case "MALE" -> Optional.of(MALE);
      case "FEMALE" -> Optional.of(FEMALE);
      case "OTHER" -> Optional.of(OTHER);
      default -> Optional.empty();
    };
  }

  /** API 경계 표기(대문자) — 저장 값과 같다. */
  public String code() {
    return name();
  }
}
