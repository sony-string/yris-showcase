package com.yris.cowatch.common.room;

import java.util.Set;
import java.util.UUID;

/**
 * 감사 일괄 조회 결과.
 *
 * @param status 방 상태
 * @param kicked 입력 사용자 중 강퇴된 사용자
 * @param nonMembers 입력 사용자 중 참여자도 강퇴자도 아닌 사용자
 */
public record RoomAuditResult(RoomAuditStatus status, Set<UUID> kicked, Set<UUID> nonMembers) {

  public RoomAuditResult {
    kicked = Set.copyOf(kicked);
    nonMembers = Set.copyOf(nonMembers);
  }
}
