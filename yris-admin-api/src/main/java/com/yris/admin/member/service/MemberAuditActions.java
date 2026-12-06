package com.yris.admin.member.service;

/**
 * 회원 관리의 기록 어휘(SPEC-FDH-294-admin-be §3.5 · ARCH-FDH-294 §4) — {@code CowatchAuditActions} 선례.
 *
 * <p>{@code target_id}는 {@code users.id}, {@code target_label}은 회원 식별번호의 소문자 정식 표기다. 계정이 파기된 뒤에도
 * 누구의 기록인지 남는다.
 */
public final class MemberAuditActions {

  public static final String TARGET_TYPE = "users";

  /** 상세 열람 한 번 — {@code detail} 없음. */
  public static final String ACTION_VIEW = "users.view";

  /** 닉네임 변경 한 번 — {@code detail}에 전후 값과 사유. 그 회원의 닉네임 판정 행을 확인됨으로 바꾼 것도 이 한 줄이 덮는다. */
  public static final String ACTION_NICKNAME_CHANGE = "users.nickname_change";

  /**
   * 닉네임 검토 「문제없음 확인」 한 번 — {@code detail}에 확인한 판정(점수 닉네임·세 점수·기준값·판정 시각).
   *
   * <p>판정 행은 회원이 다시 바꾸면 새 점수로 덮어써지므로, 무엇을 보고 확인했는지는 이 줄에만 남는다. 이미 확인된 행을 다시 확인하면(멱등 200) 남기지 않는다 —
   * 바뀐 것이 없다. 같은 {@code target_type}이라 열람·변경 기록과 함께 2년 뒤 파기된다.
   */
  public static final String ACTION_NICKNAME_REVIEW_CONFIRM = "users.nickname_review_confirm";

  private MemberAuditActions() {}
}
