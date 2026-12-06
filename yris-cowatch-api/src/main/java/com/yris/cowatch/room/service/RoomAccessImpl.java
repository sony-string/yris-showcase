package com.yris.cowatch.room.service;

import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomAuditResult;
import com.yris.cowatch.common.room.RoomAuditStatus;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomState;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * 방 접근 권한 — 동기화·채팅이 부르는 판정의 한 자리다.
 *
 * <p>Redis에 없는 방은 방 찾기 규칙(RDS 판정, 열린 방이면 복구)으로 다룬다. 참여 판정은 감사 스크립트 한 번으로 방 상태·강퇴·참여를 함께 본다 — 채팅은
 * 전송마다 이 판정을 부르므로 Redis 왕복을 늘리지 않는다.
 */
@Service
public class RoomAccessImpl implements RoomAccess {

  private final RoomLookup lookup;
  private final RoomRedisRepository redis;
  private final SnapshotAssembler snapshots;

  public RoomAccessImpl(RoomLookup lookup, RoomRedisRepository redis, SnapshotAssembler snapshots) {
    this.lookup = lookup;
    this.redis = redis;
    this.snapshots = snapshots;
  }

  @Override
  public Optional<RoomSnapshot> find(String roomId) {
    return lookup
        .find(roomId, "access")
        .flatMap(
            view ->
                switch (view) {
                  case RoomView.Open open -> Optional.of(snapshots.open(open.state(), null));
                  case RoomView.Ended ended -> Optional.of(snapshots.ended(ended.row()));
                });
  }

  @Override
  public boolean isMember(String roomId, UUID userId) {
    Membership membership = membership(roomId, userId);
    return membership == Membership.MEMBER;
  }

  @Override
  public boolean isHost(String roomId, UUID userId) {
    return openState(roomId).map(state -> state.hostId().equals(userId)).orElse(false);
  }

  @Override
  public long hostVersion(String roomId) {
    return requireOpenState(roomId).hostVersion();
  }

  @Override
  public void requireMember(String roomId, UUID userId) {
    switch (membership(roomId, userId)) {
      case NOT_FOUND -> throw new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND);
      case ENDED -> throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
      case KICKED -> throw new RoomAccessException(RoomErrorCode.KICKED);
      case NOT_MEMBER -> throw new RoomAccessException(RoomErrorCode.NOT_A_MEMBER);
      case MEMBER -> {
        // 통과
      }
    }
  }

  @Override
  public void requireHost(String roomId, UUID userId) {
    if (!requireOpenState(roomId).hostId().equals(userId)) {
      throw new RoomAccessException(RoomErrorCode.NOT_HOST);
    }
  }

  @Override
  public void requireHost(String roomId, UUID userId, long expectedHostVersion) {
    RoomState state = requireOpenState(roomId);
    if (!state.hostId().equals(userId)) {
      throw new RoomAccessException(RoomErrorCode.NOT_HOST);
    }
    if (state.hostVersion() != expectedHostVersion) {
      throw RoomAccessException.hostVersionStale(state.hostVersion());
    }
  }

  /** 참여 판정 — 감사 스크립트 한 번으로 보고, Redis에 방이 없을 때만 방 찾기 규칙으로 간다. */
  private Membership membership(String roomId, UUID userId) {
    if (RoomIds.parse(roomId).isEmpty()) {
      return Membership.NOT_FOUND;
    }
    RoomAuditResult audit = redis.audit(roomId, Set.of(userId));
    if (audit.status() == RoomAuditStatus.ABSENT) {
      Optional<RoomView> view = lookup.find(roomId, "access");
      if (view.isEmpty()) {
        return Membership.NOT_FOUND;
      }
      switch (view.get()) {
        case RoomView.Open open -> {
          // 되살렸다 — 감사를 다시 본다.
        }
        case RoomView.Ended ended -> {
          return Membership.ENDED;
        }
      }
      audit = redis.audit(roomId, Set.of(userId));
      if (audit.status() == RoomAuditStatus.ABSENT) {
        return Membership.ENDED;
      }
    }
    if (audit.kicked().contains(userId)) {
      return Membership.KICKED;
    }
    return audit.nonMembers().contains(userId) ? Membership.NOT_MEMBER : Membership.MEMBER;
  }

  private Optional<RoomState> openState(String roomId) {
    return lookup
        .find(roomId, "access")
        .flatMap(
            view ->
                switch (view) {
                  case RoomView.Open open -> Optional.of(open.state());
                  case RoomView.Ended ended -> Optional.empty();
                });
  }

  /** 열린 방의 상태 — 없는 방은 {@code room-not-found}, 끝난 방은 {@code room-ended}. */
  private RoomState requireOpenState(String roomId) {
    RoomView view =
        lookup
            .find(roomId, "access")
            .orElseThrow(() -> new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND));
    return switch (view) {
      case RoomView.Open open -> open.state();
      case RoomView.Ended ended -> throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
    };
  }

  private enum Membership {
    NOT_FOUND,
    ENDED,
    KICKED,
    NOT_MEMBER,
    MEMBER
  }
}
