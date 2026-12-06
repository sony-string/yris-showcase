package com.yris.cowatch.schedule.repository;

/** 편성 행 넣기의 결과 — 미리 확인을 지나친 경합은 DB 제약이 막고, 그 위반을 여기로 옮긴다. */
public enum SlotInsertOutcome {
  INSERTED,

  /** 다른 편성과 시간이 겹친다 — 겹침 배제 제약(SQLSTATE 23P01). */
  OVERLAP,

  /** 그 회원이 같은 주에 이미 편성했다 — 회원·주 유일 제약(SQLSTATE 23505). */
  MEMBER_WEEK_TAKEN
}
