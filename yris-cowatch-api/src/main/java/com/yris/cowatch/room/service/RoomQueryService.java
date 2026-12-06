package com.yris.cowatch.room.service;

import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.room.dto.interdomain.result.LiveRoomResult;
import com.yris.cowatch.room.dto.interdomain.result.RoomStatusResult;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** 방 단건과 내 참여 방 조회, 실시간 접속 기능의 대조가 쓰는 RDS 상태 조회. */
@Service
public class RoomQueryService {

  /** 상태 조회 한 번에 넣는 방 ID 수 — {@code IN} 목록이 한없이 길어지지 않게 나눈다. */
  static final int STATUS_BATCH = 500;

  private final RoomLookup lookup;
  private final RoomRedisRepository redis;
  private final RoomRowRepository rows;
  private final SnapshotAssembler snapshots;

  public RoomQueryService(
      RoomLookup lookup,
      RoomRedisRepository redis,
      RoomRowRepository rows,
      SnapshotAssembler snapshots) {
    this.lookup = lookup;
    this.redis = redis;
    this.rows = rows;
    this.snapshots = snapshots;
  }

  /**
   * 방 단건. 끝난 방은 종료 후 보존 기간 동안 {@code ENDED}로 답한다.
   *
   * @param viewer 받는 사용자 — 참여자가 아니면 {@code me}·{@code subscribe}가 null이다
   * @throws RoomAccessException {@code room-not-found}
   */
  public RoomSnapshot get(String roomId, UUID viewer) {
    RoomView view =
        lookup
            .find(roomId, "get")
            .orElseThrow(() -> new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND));
    return switch (view) {
      case RoomView.Open open -> snapshots.open(open.state(), viewer);
      case RoomView.Ended ended -> snapshots.ended(ended.row());
    };
  }

  /**
   * 내가 참여 중인 열린 방 — 첫 입장이 늦은 방부터.
   *
   * <p>전체 시청자 점수 집합에 있는 방만 본다. 되살아나기 전의 방은 빠진다.
   */
  public List<RoomSnapshot> participations(UUID userId) {
    Map<String, Long> joined = redis.participations(userId);
    List<Map.Entry<String, Long>> ordered = new ArrayList<>(joined.entrySet());
    ordered.sort(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()));
    List<RoomSnapshot> snapshotList = new ArrayList<>();
    for (Map.Entry<String, Long> entry : ordered) {
      redis
          .findState(entry.getKey())
          .ifPresent(state -> snapshotList.add(snapshots.open(state, userId)));
    }
    return snapshotList;
  }

  /** RDS에서 열린 방 전부 — 로비 대조와 같은 조회다. 트랜잭션을 열지 않는다. */
  public List<LiveRoomResult> listLiveRooms() {
    return rows.findLive().stream()
        .map(room -> new LiveRoomResult(RoomIds.of(room.roomUid()), room.createdAt()))
        .toList();
  }

  /**
   * 방들의 RDS 상태 — 행이 없는 방과 형식이 틀린 ID는 결과에서 빠진다(형식이 틀린 ID로는 조회하지 않는다). {@value #STATUS_BATCH}개씩 나눠 읽고
   * 트랜잭션을 열지 않는다.
   *
   * @param roomIds 대외 방 ID
   */
  public List<RoomStatusResult> findStatuses(Collection<String> roomIds) {
    List<UUID> uids =
        roomIds.stream().distinct().flatMap(id -> RoomIds.parse(id).stream()).toList();
    List<RoomStatusResult> statuses = new ArrayList<>();
    for (int from = 0; from < uids.size(); from += STATUS_BATCH) {
      rows.findEndStates(uids.subList(from, Math.min(from + STATUS_BATCH, uids.size())))
          .forEach(
              state ->
                  statuses.add(
                      new RoomStatusResult(RoomIds.of(state.roomUid()), state.status().name())));
    }
    return statuses;
  }
}
