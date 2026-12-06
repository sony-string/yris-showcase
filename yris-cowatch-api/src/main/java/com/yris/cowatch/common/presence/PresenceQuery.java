package com.yris.cowatch.common.presence;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 접속 조회 — 동기화·채팅 도메인이 부른다. 「접속」은 그 방 목적지를 구독한 연결이 하나라도 있는 것이다 — 확장 연결과 채팅 전용 연결을 함께 센다. 값은 Redis
 * 즉시값이다.
 *
 * <p>정상 종료·구독 해제는 바로 반영되고, 조용한 끊김은 하트비트 판정 때문에 30~40초 뒤에 반영된다. 방장 부재·복귀는 사건으로 내지 않으니 필요한 쪽이 이것으로
 * 묻는다. 채팅 전용 연결만 가진 방장도 접속이지만, 방장 부재 판정(60초 유예)은 확장 연결만 센다. 대체 구현이 없다 — 대체 프로파일에서도 실제 Redis 구현이 돈다.
 * Redis 오류는 {@code DataAccessException} 그대로 던진다.
 */
public interface PresenceQuery {

  /**
   * @return 그 방에 접속 중인 사용자. 끝난 방·없는 방은 빈 집합
   */
  Set<UUID> connectedUsers(String roomId);

  /**
   * @return 접속 중인 사용자 수(사용자 기준). 끝난 방·없는 방은 0
   */
  int viewerCount(String roomId);

  /**
   * @return 그 사용자가 그 방에 접속 중인지. 끝난 방·없는 방은 false
   */
  boolean isConnected(String roomId, UUID userId);

  /**
   * @return 곧 끝남 — 확장으로 연결한 회원이 없어 빈 방 마감이 걸려 있으면 그 시각. 아니거나 끝난 방·없는 방이면 빈 값
   */
  Optional<Instant> closingAt(String roomId);
}
