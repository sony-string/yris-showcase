package com.yris.admin.crossdb.core.entity;

/** {@code yris_core.nickname_ai_review.reviewed_via} — 확인됨이 된 경로. 값은 core 표의 CHECK 와 글자 그대로 같다. */
public enum NicknameReviewVia {

  /** 닉네임 검토 목록의 「문제없음 확인」. */
  CONFIRM,

  /** 어드민 닉네임 변경({@code POST /v1/members/{uid}/nickname-changes}) — 바꾼 것 자체를 확인으로 친다. */
  NICKNAME_CHANGE
}
