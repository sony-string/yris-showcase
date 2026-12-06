package com.yris.cowatch.common.realtime;

/**
 * 이 서버가 브로커에서 그 방 메시지를 받도록 묶는 자리 — (연결, 방) 쌍이 처음 생길 때 {@link #acquire}, 없어질 때 {@link #release}를 한
 * 번씩 부른다. 서버 간 브리지가 참조 수로 묶고 푼다.
 *
 * <p>티어표 ID({@code t_})도 같은 자리를 쓴다 — (티어표 세션, 티어표) 쌍마다 한 번씩이다. 방 ID({@code r_})와 겹치지 않는다.
 */
public interface RoomBinding {

  /**
   * 묶는다. 방 단위 잠금 대기까지 넣어 1초 안에 돌아오고, 잠금을 못 잡으면 {@link BindStatus#UNCONFIRMED}다. 예외를 던지지 않는다.
   *
   * @return 브로커 확인 여부
   */
  BindStatus acquire(String roomId);

  /** 푼다. */
  void release(String roomId);
}
