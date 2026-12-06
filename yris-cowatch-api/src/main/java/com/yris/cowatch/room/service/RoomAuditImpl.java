package com.yris.cowatch.room.service;

import com.yris.cowatch.common.room.RoomAudit;
import com.yris.cowatch.common.room.RoomAuditResult;
import com.yris.cowatch.common.room.RoomAuditStatus;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** 감사 일괄 조회 — 방마다 Redis 호출 한 번. 방 상태가 없어도 되살리지 않는다. */
@Service
public class RoomAuditImpl implements RoomAudit {

  private final RoomRedisRepository redis;

  public RoomAuditImpl(RoomRedisRepository redis) {
    this.redis = redis;
  }

  @Override
  public RoomAuditResult check(String roomId, Set<UUID> userIds) {
    if (RoomIds.parse(roomId).isEmpty()) {
      return new RoomAuditResult(RoomAuditStatus.ABSENT, Set.of(), Set.of());
    }
    return redis.audit(roomId, userIds);
  }
}
