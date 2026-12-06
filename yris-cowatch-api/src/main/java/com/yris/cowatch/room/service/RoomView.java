package com.yris.cowatch.room.service;

import com.yris.cowatch.room.repository.RoomRow;
import com.yris.cowatch.room.repository.RoomState;

/**
 * 방을 찾은 결과 — 열린 방은 Redis 상태, 끝난 방(종료 후 보존 기간 안)은 RDS 방 행이다. 없는 방은 빈 값으로 나타낸다.
 *
 * <p>결과를 가르는 곳은 빠짐없는 {@code switch}로 쓴다 — 종류가 늘면 빠진 곳을 컴파일러가 잡는다.
 */
sealed interface RoomView {

  /**
   * 열린 방.
   *
   * @param state Redis 방 상태
   */
  record Open(RoomState state) implements RoomView {}

  /**
   * 끝난 방 — 종료 후 보존 기간 안.
   *
   * @param row RDS 방 행
   */
  record Ended(RoomRow row) implements RoomView {}
}
