package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.usage.UsageContext;
import java.util.Set;
import java.util.UUID;

/**
 * 세션 수명 훅 — 방 구독·해제·연결 끊김을 접속 상태(presence)에 알리는 자리. 실시간 연결 기반이 부르고 접속 상태가 구현한다.
 *
 * <p>모든 훅은 그 연결의 잠금을 잡은 스레드에서 불린다. 구현은 {@link LocalSessionRegistry} 조회를 잠금 없이 써야 한다(교착을 만들지 않는다).
 * 같은 (연결, 방)에 대해 구독 훅과 해제 훅은 짝을 이룬다.
 */
public interface SessionLifecycleListener {

  /**
   * 그 연결이 그 방을 처음 구독한다(방 목적지 셋 중 첫 목적지).
   *
   * @throws org.springframework.dao.DataAccessException Redis 오류는 스프링 데이터 접근 예외 그대로 — 순간 장애면 구독을 다시
   *     처리하고, 아니면 {@code internal-error}로 알린다
   * @throws SessionLifecycleStoppedException 종료 중이라 접속을 더하지 않을 때
   */
  void onRoomSubscribed(String connectionId, UUID userId, String roomId);

  /** 그 연결의 그 방 구독이 모두 풀렸거나 거둬졌다. 던지지 않는 것이 계약이다 — 던지면 로컬 정리를 마치고 삼킨다. */
  void onRoomReleased(String connectionId, UUID userId, String roomId);

  /** 연결이 닫혔다. 던지지 않는 것이 계약이다 — 던지면 로컬 정리를 마치고 삼킨다. */
  void onDisconnected(String connectionId, UUID userId, Set<String> roomIds);

  /**
   * {@link #onRoomReleased(String, UUID, String)}에 그 연결의 이용 사건 기록 문맥을 더해 부른다 — 실시간 연결 기반은 이쪽을 부른다.
   * 문맥이 필요 없는 구현은 그대로 둔다.
   *
   * @param usage 그 연결의 기록 문맥
   */
  default void onRoomReleased(String connectionId, UUID userId, String roomId, UsageContext usage) {
    onRoomReleased(connectionId, userId, roomId);
  }

  /**
   * {@link #onDisconnected(String, UUID, Set)}에 그 연결의 이용 사건 기록 문맥을 더해 부른다 — 실시간 연결 기반은 이쪽을 부른다. 문맥이
   * 필요 없는 구현은 그대로 둔다.
   *
   * @param usage 그 연결의 기록 문맥
   */
  default void onDisconnected(
      String connectionId, UUID userId, Set<String> roomIds, UsageContext usage) {
    onDisconnected(connectionId, userId, roomIds);
  }
}
