package com.yris.cowatch.room.service;

import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRepository;
import com.yris.cowatch.room.repository.RoomRow;
import com.yris.cowatch.room.repository.RoomRowRepository;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * 방을 찾는다 — Redis에 없으면 RDS 방 행으로 판정하고, 열린 방이면 그 자리에서 되살린다.
 *
 * <p>끝난 방은 Redis에서 즉시 지워지므로 끝남 판정의 원천은 RDS 하나다: 끝난 지 보존 기간(24시간) 안이면 끝난 방, 지나면 없는 방이다. 형식이 틀린 ID는
 * RDS를 조회하지 않는다.
 */
@Service
public class RoomLookup {

  private final RoomRedisRepository redis;
  private final RoomRepository rooms;
  private final RoomRowRepository rows;
  private final RoomRestorer restorer;
  private final RoomProperties properties;
  private final Clock clock;

  public RoomLookup(
      RoomRedisRepository redis,
      RoomRepository rooms,
      RoomRowRepository rows,
      RoomRestorer restorer,
      RoomProperties properties,
      Clock clock) {
    this.redis = redis;
    this.rooms = rooms;
    this.rows = rows;
    this.restorer = restorer;
    this.properties = properties;
    this.clock = clock;
  }

  /**
   * @param roomId 대외 방 ID
   * @param trigger 복구가 일어나면 지표에 붙일 경로 이름
   * @return 없는 방·보존 기간이 지난 끝난 방·형식이 틀린 ID면 빈 값
   */
  Optional<RoomView> find(String roomId, String trigger) {
    Optional<UUID> roomUid = RoomIds.parse(roomId);
    if (roomUid.isEmpty()) {
      return Optional.empty();
    }
    Optional<RoomView> open = redis.findState(roomId).map(RoomView.Open::new);
    if (open.isPresent()) {
      return open;
    }
    Optional<RoomRow> row = rooms.findByRoomUid(roomUid.get()).map(RoomRow::of);
    if (row.isEmpty()) {
      return Optional.empty();
    }
    if (row.get().isLive()) {
      restorer.restore(row.get(), trigger);
      open = redis.findState(roomId).map(RoomView.Open::new);
      if (open.isPresent()) {
        return open;
      }
      // 되살린 뒤 곧바로 끝났다 — 다시 읽은 행으로 끝난 방 규칙을 따른다.
      row = rows.find(roomUid.get());
      if (row.isEmpty() || row.get().isLive()) {
        return Optional.empty();
      }
    }
    return endedWithinRetention(row.get());
  }

  /** 끝난 방 행 — 보존 기간 안이면 끝난 방, 지났으면 빈 값. */
  Optional<RoomView> endedWithinRetention(RoomRow row) {
    boolean retained =
        row.endedAt() != null
            && row.endedAt().plus(properties.endedRoomRetention()).isAfter(clock.instant());
    return retained ? Optional.of(new RoomView.Ended(row)) : Optional.empty();
  }
}
