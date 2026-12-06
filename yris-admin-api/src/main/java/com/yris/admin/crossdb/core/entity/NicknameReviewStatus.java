package com.yris.admin.crossdb.core.entity;

/**
 * {@code yris_core.nickname_ai_review.status} — 어드민 검토 상태. 값은 core 표의 CHECK 와 글자 그대로 같다.
 *
 * <p>상수 이름을 그대로 저장한다({@code @Enumerated(EnumType.STRING)}). 저장값이 대문자 이름이라 변환기가 필요 없다.
 */
public enum NicknameReviewStatus {

  /** 아직 아무도 보지 않았다 — 회원이 닉네임을 바꿔 다시 판정되면 core-api 가 이 값으로 되돌린다. */
  UNREVIEWED,

  /** 어드민이 「문제없음 확인」을 눌렀거나 닉네임을 직접 바꿨다. 누가·언제·어떻게는 {@code reviewed_*} 셋이 말한다. */
  REVIEWED
}
