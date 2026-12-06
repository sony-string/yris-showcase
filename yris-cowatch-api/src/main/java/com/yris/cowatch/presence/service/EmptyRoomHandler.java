package com.yris.cowatch.presence.service;

/** 빈 방 만료 처리 — 빈 방·회차 완료 종료가 구현한다. 방 처리 잠금 안 스윕 스레드에서 불린다. */
public interface EmptyRoomHandler {

  /**
   * @param roomId 빈 채로 마감이 지난 방
   * @return 처리 결과 — 스윕이 이어서 할 일을 정한다
   */
  EmptyRoomOutcome onEmptyExpired(String roomId);
}
