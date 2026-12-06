package com.yris.cowatch.common.room;

import java.time.Duration;

/**
 * 방 종료 뒤처리(종료 알림·접속 상태 키 청소)가 다 끝나기를 기다린다 — 실시간 접속 기능이 구현하고, 대체 구현의 초기화가 고정 방 행을 다시 넣기 전에 부른다.
 *
 * <p>뒤처리는 종료 사건을 받은 뒤 방의 RDS 상태를 다시 읽어 열린 방이면 건너뛴다. 그래서 초기화가 기다리지 않고 행을 다시 넣으면, 끝낸 방의 종료 알림이 나가지
 * 않는다.
 */
public interface RoomCloseDrain {

  /**
   * 대기 중·진행 중 뒤처리가 0이 될 때까지 기다린다.
   *
   * @param timeout 기다리는 한도
   * @return 한도 안에 비었는지
   */
  boolean awaitIdle(Duration timeout);
}
