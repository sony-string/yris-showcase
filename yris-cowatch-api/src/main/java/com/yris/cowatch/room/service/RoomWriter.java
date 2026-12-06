package com.yris.cowatch.room.service;

import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.room.entity.Room;
import com.yris.cowatch.room.entity.RoomParticipation;
import com.yris.cowatch.room.repository.RoomParticipationRepository;
import com.yris.cowatch.room.repository.RoomRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleLinkResult;
import com.yris.cowatch.schedule.service.ScheduleException;
import com.yris.cowatch.schedule.service.ScheduleRoomLinker;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자를 방장으로 만드는 RDS 쓰기 — 방 생성(방 행 + 생성자 참여 행)과 방장 교체를 각각 한 트랜잭션으로 한다. Redis 쓰기·잠금 해제·사건 발행은 모두 이 커밋
 * 뒤다.
 *
 * <p>두 쓰기 모두 맨 앞에서 새 방장의 사람 잠금을 잡고 그 사람이 방장인 열린 방을 본다. 같은 사람을 두고 생성과 교체(또는 두 방의 교체)가 겹쳐도 뒤쪽이 앞쪽 커밋을
 * 보고 판단한다 — 생성은 상한에 걸리면 거절하고, 교체는 호출자가 허용했을 때만 다른 열린 방의 방장을 새 방장으로 만든다.
 *
 * <p>편성 방(시스템 계정이 편성 ID를 실은 생성)은 방 행·참여 행을 쓴 뒤 같은 트랜잭션에서 편성에 방을 잇는다 — 편성 검사에 걸리면 방 행까지 함께 되돌아간다.
 */
@Service
@Transactional
public class RoomWriter {

  private final RoomRepository rooms;
  private final RoomParticipationRepository participations;
  private final RoomRowRepository rows;
  private final RoomProperties properties;
  private final ScheduleRoomLinker schedules;

  public RoomWriter(
      RoomRepository rooms,
      RoomParticipationRepository participations,
      RoomRowRepository rows,
      RoomProperties properties,
      ScheduleRoomLinker schedules) {
    this.rooms = rooms;
    this.participations = participations;
    this.rows = rows;
    this.properties = properties;
    this.schedules = schedules;
  }

  /**
   * 저장한 방.
   *
   * @param room 저장한 방 행
   * @param scheduledStartsAt 편성에 이었으면 그 편성의 시작 시각, 아니면 null
   * @param replacedRoomUid 편성에 이었고 그 편성에 바로 전까지 이어져 있던 방이 있으면 그 방, 아니면 null
   */
  public record Inserted(Room room, Instant scheduledStartsAt, UUID replacedRoomUid) {

    /** 옛 방 없이 — 편성 방이 아니거나 처음 잇는 편성. */
    public Inserted(Room room, Instant scheduledStartsAt) {
      this(room, scheduledStartsAt, null);
    }
  }

  /**
   * @param roomUid 대외 방 ID
   * @param spec 방제·작품·회차 범위
   * @param creator 생성자 — 곧 방장
   * @param now 생성 시각
   * @param scheduleSlotId 이을 편성 ID. null이면 잇지 않는다
   * @return 저장한 방 행과 이은 편성의 시작 시각
   */
  public Inserted insertPublicRoom(
      UUID roomUid, Room.RoomSpec spec, UUID creator, Instant now, String scheduleSlotId) {
    return insert(Room.openPublic(roomUid, spec, creator, now), scheduleSlotId);
  }

  /**
   * @param roomUid 대외 방 ID
   * @param spec 방제·작품·회차 범위
   * @param creator 생성자 — 곧 방장
   * @param now 생성 시각
   * @param joinCodeHash 입장 코드의 BCrypt 해시
   * @param scheduleSlotId 이을 편성 ID. null이면 잇지 않는다
   * @return 저장한 방 행과 이은 편성의 시작 시각
   */
  public Inserted insertPrivateRoom(
      UUID roomUid,
      Room.RoomSpec spec,
      UUID creator,
      Instant now,
      String joinCodeHash,
      String scheduleSlotId) {
    return insert(Room.openPrivate(roomUid, spec, creator, now, joinCodeHash), scheduleSlotId);
  }

  /**
   * 방장을 바꾼다 — 조건은 {@link RoomRowRepository#changeHostIfExpected}와 같다.
   *
   * @param allowHostElsewhere 거짓이면 새 방장이 이 방이 아닌 열린 방의 방장일 때 바꾸지 않고 {@code HOST_ELSEWHERE}다
   */
  public HostUpdate changeHost(
      UUID roomUid,
      UUID newHostUid,
      long expectedHostVersion,
      Instant at,
      boolean allowHostElsewhere) {
    rows.lockHost(newHostUid);
    if (!allowHostElsewhere && rows.hostsLiveRoomOtherThan(newHostUid, roomUid)) {
      return HostUpdate.of(HostUpdate.Outcome.HOST_ELSEWHERE);
    }
    return rows.changeHostIfExpected(roomUid, newHostUid, expectedHostVersion, at)
        .map(HostUpdate::changed)
        .orElseGet(() -> HostUpdate.of(HostUpdate.Outcome.UNCHANGED));
  }

  /**
   * @throws RoomAccessException {@code host-room-limit-reached} — 생성 잠금 안 미리 확인 뒤 위임으로 방장이 됐으면(편성
   *     방은 세지 않는다)
   * @throws ScheduleException {@code schedule-slot-not-found} · {@code schedule-slot-mismatch} ·
   *     {@code schedule-slot-not-open} — 방 행도 함께 되돌아간다
   */
  private Inserted insert(Room opened, String scheduleSlotId) {
    rows.lockHost(opened.getHostUid());
    // 편성 방은 봇이 일반 방과 따로 연다 — 방장 방 수 상한을 세지 않는다(cowatch-api#47).
    boolean counted = !opened.isCreatedBySystem() || scheduleSlotId == null;
    if (counted && rows.countLiveHosted(opened.getHostUid()) >= properties.hostRoomLimit()) {
      throw new RoomAccessException(RoomErrorCode.HOST_ROOM_LIMIT_REACHED);
    }
    Room room = rooms.save(opened);
    participations.save(RoomParticipation.creatorOf(room));
    if (scheduleSlotId == null) {
      return new Inserted(room, null);
    }
    ScheduleLinkResult linked =
        schedules.link(
            scheduleSlotId,
            room.getCowatchTitleId(),
            room.getStartCowatchEpisodeId(),
            room.getEndCowatchEpisodeId(),
            room.getProvider(),
            room.getRoomUid());
    return new Inserted(room, linked.startsAt(), linked.previousRoomUid());
  }
}
