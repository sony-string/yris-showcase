package com.yris.core.users.dto.interdomain.result;

/**
 * 시스템 계정 첫 RT 발급 전의 계정 판정 (SPEC-FDH-336-core-be §3.3).
 *
 * <p>발급은 {@code ACTIVE}일 때뿐이다. 나머지 셋은 응답에서는 같은 404로 모이고 서버 로그의 사유로만 갈린다 — 갈라 주면 회원 계정의 존재가 응답만으로
 * 읽힌다.
 */
public record SystemAccountResult(Verdict verdict) {

  /** 사유 순서는 행 없음 → 회원(지움 여부 무관) → 지운 시스템 계정이다. */
  public enum Verdict {
    ACTIVE,
    NOT_FOUND,
    MEMBER,
    DELETED
  }

  public boolean isActive() {
    return verdict == Verdict.ACTIVE;
  }
}
