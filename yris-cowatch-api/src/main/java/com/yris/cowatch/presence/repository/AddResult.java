package com.yris.cowatch.presence.repository;

/**
 * 연결 추가 결과.
 *
 * @param outcome 결과
 * @param firstConnection 그 사용자의 그 방 첫 확장 연결인지 — 발행 요청 계기
 * @param viewerCount 추가 뒤 확장 연결로 접속한 사용자 수 — 채팅 전용 연결은 세지 않는다
 * @param graceResolved 유예의 부재 방장이 돌아와 유예·보류를 지웠는지
 * @param createdRoomGrace 지운 유예가 방을 만들 때 건 것인지 — 방장의 첫 입장이지 복귀가 아니다
 */
public record AddResult(
    Outcome outcome,
    boolean firstConnection,
    long viewerCount,
    boolean graceResolved,
    boolean createdRoomGrace) {

  /** 방을 만들 때 건 유예가 아닌 결과. */
  public AddResult(
      Outcome outcome, boolean firstConnection, long viewerCount, boolean graceResolved) {
    this(outcome, firstConnection, viewerCount, graceResolved, false);
  }

  /** 추가 결과. */
  public enum Outcome {
    /** 새로 적었다. */
    ADDED,
    /** 이미 있던 쌍이다. */
    EXISTS,
    /** 방 상태가 없다(끝났거나 되살아나기 전) — 아무것도 쓰지 않았다. */
    ROOM_ABSENT
  }
}
