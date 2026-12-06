package com.yris.cowatch.common.event;

import java.util.UUID;

/**
 * 그 사용자의 그 방 구독을 모든 서버에서 거두게 하는 요청 — 방 도메인이 정의하고 실시간 접속 기능이 구현한다. 강퇴가 응답 전에 부른다.
 *
 * <p>연결은 남는다 — 한 연결이 방 여러 개를 구독할 수 있어, 거두는 것은 그 방 구독뿐이다.
 */
public interface SessionControl {

  /**
   * 그 방 구독을 거두게 한다. 멱등이다.
   *
   * @param roomId 방
   * @param userId 회수할 사용자
   * @throws RuntimeException 요청을 내보내지 못했으면 — 호출자는 같은 요청을 다시 보낸다
   */
  void revoke(String roomId, UUID userId);
}
