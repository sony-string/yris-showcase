package com.yris.cowatch.presence.repository;

/**
 * 빈 방 원소 판정.
 *
 * @param outcome 결과
 * @param score {@code PROCEED}일 때 읽은 점수
 * @param guestsLeft {@code PROCEED}일 때 아직 확장으로 연결해 있는 비회원 수 — 회원이 모두 나가 비회원만 남은 채 끝나는 방을 가른다
 */
public record EmptyClaim(Outcome outcome, String score, long guestsLeft) {

  /** 판정 결과. */
  public enum Outcome {
    /** 원소가 없다. */
    GONE,
    /** 아직 마감 전이다. */
    NOT_DUE,
    /** 방 상태가 없다 — 원소 셋을 지웠다. */
    ROOM_ABSENT,
    /** 확장으로 연결한 회원이 있다 — 원소를 지웠다. */
    STALE,
    /** 빈 방 처리기를 부른다. */
    PROCEED
  }
}
