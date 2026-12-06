package com.yris.cowatch.room.repository;

/** 강퇴 스크립트의 판정. */
public enum KickOutcome {
  /** 방 상태가 Redis에 없다 — RDS로 다시 판정한다. */
  MISSING,
  /** 요청자가 지금 방장이 아니다 — 대상 상태는 보지 않았다. */
  NOT_HOST,
  /** 대상이 방장 자신이다. */
  SELF,
  /** 대상이 이미 강퇴돼 있다 — 아무것도 바꾸지 않았다. */
  ALREADY_KICKED,
  /** 대상이 참여자도 강퇴자도 아니다. */
  NOT_MEMBER,
  /** 참여자 set·입장 순서에서 빼고 강퇴 set에 넣었다. */
  KICKED
}
