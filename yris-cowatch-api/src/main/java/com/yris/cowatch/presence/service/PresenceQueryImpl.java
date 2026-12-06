package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.presence.MemberList;
import com.yris.cowatch.common.presence.MemberListReader;
import com.yris.cowatch.common.presence.PresenceQuery;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** 접속 조회와 스냅샷용 참여자 목록 — Redis 즉시값이다. 방 상태가 없는 방은 빈 집합·0·접속 아님, 발행 전 방은 빈 목록·버전 0이다. */
@Service
public class PresenceQueryImpl implements PresenceQuery, MemberListReader {

  private final PresenceRedisRepository repository;
  private final PresenceMetrics metrics;

  public PresenceQueryImpl(PresenceRedisRepository repository, PresenceMetrics metrics) {
    this.repository = repository;
    this.metrics = metrics;
  }

  @Override
  public Set<UUID> connectedUsers(String roomId) {
    return repository.connectedUsers(roomId);
  }

  @Override
  public int viewerCount(String roomId) {
    return (int) repository.viewerCount(roomId);
  }

  @Override
  public boolean isConnected(String roomId, UUID userId) {
    return repository.isConnected(roomId, userId);
  }

  @Override
  public Optional<Instant> closingAt(String roomId) {
    return repository.closingAt(roomId);
  }

  @Override
  public MemberList members(String roomId) {
    MemberList members = repository.memberSnapshot(roomId);
    metrics.snapshotMembers(members.userIds().size());
    return members;
  }
}
