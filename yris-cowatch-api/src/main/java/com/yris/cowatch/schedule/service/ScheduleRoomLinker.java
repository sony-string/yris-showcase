package com.yris.cowatch.schedule.service;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleLinkResult;
import com.yris.cowatch.schedule.repository.ScheduleSlotRepository;
import com.yris.cowatch.schedule.repository.ScheduleSlotRow;
import com.yris.cowatch.schedule.repository.WeekSlot;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 편성과 방 잇기 — 방 도메인이 방 만들기·방 요약 복구에서 부른다(편성표 계약 「봇 방과 잇기」).
 *
 * <p>편성 표만 본다. 작품 조회·방 도메인을 부르지 않는다 — 방이 이 빈을 부르므로 거꾸로 부르면 빈 순환이 된다. 편성 ID 형식이 틀리면 DB를 조회하지 않고 없는
 * 편성으로 답한다. 취소된 편성은 없는 편성이다.
 */
@Slf4j
@Service
public class ScheduleRoomLinker {

  /** API {@code slotId}의 모양 — UUID 정규 표기. */
  private static final Pattern SLOT_ID =
      Pattern.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

  private final ScheduleSlotRepository slots;
  private final Clock clock;
  private final ScheduleProperties properties;

  public ScheduleRoomLinker(
      ScheduleSlotRepository slots, Clock clock, ScheduleProperties properties) {
    this.slots = slots;
    this.clock = clock;
    this.properties = properties;
  }

  /**
   * 시스템 계정이 편성 방을 열 때 — 호출자 트랜잭션 안에서 편성 행을 잠그고 검사한 뒤 방을 잇는다. 반환은 편성 시작 시각과 바로 전에 이어져 있던 방. 열 수 있는
   * 창은 시작 − 봇 잇기 창({@code yris.schedule.link-opens-before})부터 끝 시각 직전까지다. 회원 취소도 같은 행을 잠가, 둘이 겹치면
   * 먼저 잠근 쪽만 이긴다.
   *
   * <p>이미 다른 방이 이어져 있으면 새 방으로 바꾼다(방이 마지막 화 완료가 아닌 이유로 끝나 봇이 다시 연 경우). 이어진 방이 마지막 화 완료로 끝난 편성은 끝 시각
   * 전이어도 다시 열 수 없다. 호출자 트랜잭션이 롤백되면 잇기도 함께 되돌아간다. 옛 방이 아직 살아 있으면 그 로비 요약의 편성 시작 시각은 호출자가 지운다.
   *
   * @param scheduleSlotId 방 만들기 몸통의 편성 ID(API {@code slotId})
   * @param provider 새 방 OTT — 편성 OTT와 달라도 {@code schedule-slot-mismatch}다(SD-22)
   * @param roomUid 새 방
   * @return 편성 시작 시각과 옛 방(처음 잇는 편성이면 null)
   * @throws ScheduleException {@code schedule-slot-not-found}(없음·취소됨) · {@code
   *     schedule-slot-mismatch} · {@code schedule-slot-not-open}(창 밖이거나 이어진 방이 마지막 화 완료로 끝남)
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public ScheduleLinkResult link(
      String scheduleSlotId,
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      OttProvider provider,
      UUID roomUid) {
    UUID slotId =
        parseSlotId(scheduleSlotId)
            .orElseThrow(() -> new ScheduleException(ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND));
    WeekSlot locked =
        slots
            .findForUpdate(slotId)
            .orElseThrow(() -> new ScheduleException(ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND));
    ScheduleSlotRow slot = locked.slot();
    if (slot.cowatchTitleId() != cowatchTitleId
        || slot.startCowatchEpisodeId() != startCowatchEpisodeId
        || slot.endCowatchEpisodeId() != endCowatchEpisodeId
        || slot.provider() != provider) {
      throw new ScheduleException(ScheduleErrorCode.SCHEDULE_SLOT_MISMATCH);
    }
    Instant now = clock.instant();
    if (now.isBefore(slot.startsAt().minus(properties.linkOpensBefore()))
        || !now.isBefore(slot.endsAt())
        || locked.roomCompleted()) {
      throw new ScheduleException(ScheduleErrorCode.SCHEDULE_SLOT_NOT_OPEN);
    }
    slots.linkRoom(slotId, roomUid, now);
    log.atInfo()
        .setMessage("schedule.slot.link")
        .addKeyValue("slotId", slotId)
        .addKeyValue("roomUid", roomUid)
        .addKeyValue("previousRoomUid", slot.roomUid())
        .log();
    return new ScheduleLinkResult(slot.startsAt(), slot.roomUid());
  }

  /** 방 요약 복구용 — 이 방이 지금 이어진 편성의 시작 시각. 없으면 empty. */
  public Optional<Instant> scheduledStartsAt(UUID roomUid) {
    return slots.startsAtOfRoom(roomUid);
  }

  /** 편성 ID를 UUID로 — 형식이 틀리면 빈 값. 회원 취소의 경로 값도 같은 규칙으로 푼다. */
  static Optional<UUID> parseSlotId(String scheduleSlotId) {
    if (scheduleSlotId == null || !SLOT_ID.matcher(scheduleSlotId).matches()) {
      return Optional.empty();
    }
    return Optional.of(UUID.fromString(scheduleSlotId));
  }
}
