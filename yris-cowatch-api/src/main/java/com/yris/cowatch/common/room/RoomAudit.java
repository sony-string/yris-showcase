package com.yris.cowatch.common.room;

import java.util.Set;
import java.util.UUID;

/**
 * 한 방의 여러 사용자를 한 번에 대조한다 — 실시간 접속 기능이 연결의 방 구독을 방 상태와 주기적으로 맞출 때 쓰는 방 도메인 내부 조회다(계약 밖).
 *
 * <p>Redis 호출이 (방, 사용자) 수가 아니라 방 수에 비례하게 하려는 것이다. 방 상태가 없어도 복구하지 않고 {@link RoomAuditStatus#ABSENT}만
 * 돌려준다 — 그 방의 판정(복구·끝난 방)은 호출자가 {@link RoomAccess#find}로 한다.
 */
public interface RoomAudit {

  /**
   * @param roomId 방
   * @param userIds 대조할 사용자
   */
  RoomAuditResult check(String roomId, Set<UUID> userIds);
}
