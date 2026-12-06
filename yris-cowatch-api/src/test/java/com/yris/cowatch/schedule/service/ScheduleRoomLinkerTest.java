package com.yris.cowatch.schedule.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleLinkResult;
import com.yris.cowatch.schedule.repository.ScheduleSlotRepository;
import com.yris.cowatch.schedule.repository.ScheduleSlotRow;
import com.yris.cowatch.schedule.repository.WeekSlot;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

/**
 * 편성 방 잇기의 판정 — 없는(취소된) 편성 404, 작품·회차 다름 422, 열 수 있는 창(시작 1시간 5분 전 ~ 끝) 밖·마지막 화 완료 422, 다시 잇기.
 * 잠금·갱신 SQL은 저장소 테스트가 본다.
 */
class ScheduleRoomLinkerTest {

  private static final UUID SLOT = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");
  private static final UUID OLD_ROOM = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7b");
  private static final UUID NEW_ROOM = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7c");

  /** 수 21:00 KST 시작, 52분. */
  private static final Instant STARTS_AT = Instant.parse("2026-10-28T12:00:00Z");

  private static final Instant ENDS_AT = STARTS_AT.plusSeconds(52 * 60);

  /** 봇 잇기 창이 열리는 시각 — 시작 1시간 5분 전(설정 기본값). */
  private static final Instant OPENS_AT = STARTS_AT.minus(Duration.ofMinutes(65));

  private final ScheduleSlotRepository slots = mock(ScheduleSlotRepository.class);

  private ScheduleRoomLinker linkerAt(Instant now) {
    return new ScheduleRoomLinker(
        slots, Clock.fixed(now, ZoneOffset.UTC), ScheduleServiceTest.PROPERTIES);
  }

  /** 이어진 방이 없으면 방 상태 없음, 있으면 살아 있는 방. */
  private void slotLinkedTo(UUID roomUid) {
    slotLinkedTo(roomUid, roomUid == null ? null : RoomStatus.LIVE, null);
  }

  private void slotLinkedTo(UUID roomUid, RoomStatus roomStatus, String roomEndReason) {
    when(slots.findForUpdate(SLOT))
        .thenReturn(
            Optional.of(
                new WeekSlot(
                    new ScheduleSlotRow(
                        SLOT,
                        Instant.parse("2026-10-25T15:00:00Z"),
                        STARTS_AT,
                        ENDS_AT,
                        3,
                        10,
                        11,
                        UUID.fromString("00000000-0000-7000-8000-000000000001"),
                        roomUid,
                        null),
                    roomStatus,
                    roomEndReason)));
  }

  private static void assertRejected(ThrowingCallable call, ScheduleErrorCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            ScheduleException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
  }

  @Test
  @DisplayName("정확히 시작 1시간 5분 전에 방을 이으면 편성 시작 시각과 옛 방 없음(null)을 돌려주고 편성 행에 방을 적는다")
  void linksAtOpeningBoundary() {
    slotLinkedTo(null);

    ScheduleLinkResult linked =
        linkerAt(OPENS_AT).link(SLOT.toString(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM);

    assertThat(linked).isEqualTo(new ScheduleLinkResult(STARTS_AT, null));
    verify(slots).linkRoom(SLOT, NEW_ROOM, OPENS_AT);
  }

  @Test
  @DisplayName("admin-api가 방을 여는 시작 1시간 전(v1의 30분 창 밖)에도 이을 수 있다")
  void linksAtAdminOpeningTime() {
    slotLinkedTo(null);
    Instant adminOpens = STARTS_AT.minus(Duration.ofHours(1));

    assertThat(linkerAt(adminOpens).link(SLOT.toString(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM))
        .isEqualTo(new ScheduleLinkResult(STARTS_AT, null));
    verify(slots).linkRoom(SLOT, NEW_ROOM, adminOpens);
  }

  @ParameterizedTest(name = "[{0}ns 전]")
  @ValueSource(longs = {1, 1_000_000_000})
  @DisplayName("창이 열리기 1ns·1초 전이면 422 schedule-slot-not-open")
  void rejectsJustBeforeOpening(long nanosBefore) {
    slotLinkedTo(null);

    assertRejected(
        () ->
            linkerAt(OPENS_AT.minusNanos(nanosBefore))
                .link(SLOT.toString(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM),
        ScheduleErrorCode.SCHEDULE_SLOT_NOT_OPEN);
    verify(slots, never()).linkRoom(any(), any(), any());
  }

  @Test
  @DisplayName("이미 살아 있는 방이 이어진 편성도 새 방으로 바꿔 잇고 옛 방을 돌려준다 — 방이 폭파돼 봇이 다시 연 경우")
  void relinksToNewRoom() {
    slotLinkedTo(OLD_ROOM);
    Instant during = STARTS_AT.plusSeconds(600);

    ScheduleLinkResult linked =
        linkerAt(during)
            .link(SLOT.toString().toUpperCase(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM);

    assertThat(linked).isEqualTo(new ScheduleLinkResult(STARTS_AT, OLD_ROOM));
    verify(slots).linkRoom(SLOT, NEW_ROOM, during);
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(strings = {"EMPTY_TIMEOUT", "RESET"})
  @DisplayName("이어진 방이 마지막 화 완료가 아닌 이유로 끝났으면 끝 시각 전에 새 방으로 다시 잇는다")
  void relinksAfterRoomEndedOtherwise(String endReason) {
    slotLinkedTo(OLD_ROOM, RoomStatus.ENDED, endReason);
    Instant during = STARTS_AT.plusSeconds(600);

    assertThat(linkerAt(during).link(SLOT.toString(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM))
        .isEqualTo(new ScheduleLinkResult(STARTS_AT, OLD_ROOM));
    verify(slots).linkRoom(SLOT, NEW_ROOM, during);
  }

  @Test
  @DisplayName("이어진 방이 마지막 화 완료(EPISODE_COMPLETED)로 끝난 편성은 끝 시각 전이어도 422 schedule-slot-not-open")
  void rejectsAfterRoomCompleted() {
    slotLinkedTo(OLD_ROOM, RoomStatus.ENDED, "EPISODE_COMPLETED");

    assertRejected(
        () ->
            linkerAt(STARTS_AT.plusSeconds(600))
                .link(SLOT.toString(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM),
        ScheduleErrorCode.SCHEDULE_SLOT_NOT_OPEN);
    verify(slots, never()).linkRoom(any(), any(), any());
  }

  @Test
  @DisplayName("마지막 화 완료로 끝난 편성이어도 작품·회차가 다르면 422 schedule-slot-mismatch가 먼저다")
  void mismatchBeforeCompleted() {
    slotLinkedTo(OLD_ROOM, RoomStatus.ENDED, "EPISODE_COMPLETED");

    assertRejected(
        () ->
            linkerAt(STARTS_AT.plusSeconds(600))
                .link(SLOT.toString(), 4, 10, 11, OttProvider.NETFLIX, NEW_ROOM),
        ScheduleErrorCode.SCHEDULE_SLOT_MISMATCH);
  }

  @ParameterizedTest(name = "[{0}]")
  @NullAndEmptySource
  @ValueSource(
      strings = {"not-a-uuid", "1-1-1-1-1", "0193f7a26c1e7b3d9a401f2e3d4c5b6a", "r_0193f7a2"})
  @DisplayName("편성 ID 모양이 틀리면 DB를 보지 않고 404 schedule-slot-not-found")
  void rejectsMalformedId(String slotId) {
    assertRejected(
        () -> linkerAt(STARTS_AT).link(slotId, 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM),
        ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND);
    verifyNoInteractions(slots);
  }

  @Test
  @DisplayName("편성 행이 없거나 취소됐으면(잠금 조회가 빈 값) 404 schedule-slot-not-found")
  void rejectsUnknownSlot() {
    when(slots.findForUpdate(SLOT)).thenReturn(Optional.empty());

    assertRejected(
        () -> linkerAt(STARTS_AT).link(SLOT.toString(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM),
        ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND);
    assertThat(ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND.status()).isEqualTo(HttpStatus.NOT_FOUND);
  }

  @ParameterizedTest(name = "[작품 {0}, {1}~{2}]")
  @CsvSource({"4, 10, 11", "3, 9, 11", "3, 10, 12"})
  @DisplayName("작품·시작·끝 회차 중 하나라도 편성과 다르면 422 schedule-slot-mismatch — 창 밖이어도 이것이 먼저다")
  void rejectsMismatch(long titleId, long start, long end) {
    slotLinkedTo(null);

    assertRejected(
        () ->
            linkerAt(ENDS_AT.plusSeconds(3600))
                .link(SLOT.toString(), titleId, start, end, OttProvider.NETFLIX, NEW_ROOM),
        ScheduleErrorCode.SCHEDULE_SLOT_MISMATCH);
    verify(slots, never()).linkRoom(any(), any(), any());
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 70 — 넷플릭스 편성에 넷플릭스 방은 지금과 같이 잇고, TVING 방은 422 schedule-slot-mismatch로 잇지 않는다")
  void comparesProvider() {
    slotLinkedTo(null);

    assertRejected(
        () -> linkerAt(OPENS_AT).link(SLOT.toString(), 3, 10, 11, OttProvider.TVING, NEW_ROOM),
        ScheduleErrorCode.SCHEDULE_SLOT_MISMATCH);
    verify(slots, never()).linkRoom(any(), any(), any());

    assertThat(linkerAt(OPENS_AT).link(SLOT.toString(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM))
        .isEqualTo(new ScheduleLinkResult(STARTS_AT, null));
    verify(slots).linkRoom(SLOT, NEW_ROOM, OPENS_AT);
  }

  @Test
  @DisplayName("FDH-409 — TVING 편성에 TVING 방은 잇고, 넷플릭스 방은 422 schedule-slot-mismatch다")
  void tvingSlot() {
    when(slots.findForUpdate(SLOT))
        .thenReturn(
            Optional.of(
                new WeekSlot(
                    new ScheduleSlotRow(
                        SLOT,
                        Instant.parse("2026-10-25T15:00:00Z"),
                        STARTS_AT,
                        ENDS_AT,
                        3,
                        10,
                        11,
                        null,
                        null,
                        null,
                        OttProvider.TVING),
                    null,
                    null)));

    assertRejected(
        () -> linkerAt(OPENS_AT).link(SLOT.toString(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM),
        ScheduleErrorCode.SCHEDULE_SLOT_MISMATCH);
    assertThat(linkerAt(OPENS_AT).link(SLOT.toString(), 3, 10, 11, OttProvider.TVING, NEW_ROOM))
        .isEqualTo(new ScheduleLinkResult(STARTS_AT, null));
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(strings = {"2026-10-28T10:00:00Z", "2026-10-28T12:52:00Z", "2026-10-28T13:30:00Z"})
  @DisplayName("지금이 시작 1시간 5분 전보다 이르거나 끝 시각 이후면 422 schedule-slot-not-open")
  void rejectsOutsideOpenWindow(String now) {
    slotLinkedTo(null);

    assertRejected(
        () ->
            linkerAt(Instant.parse(now))
                .link(SLOT.toString(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM),
        ScheduleErrorCode.SCHEDULE_SLOT_NOT_OPEN);
    verify(slots, never()).linkRoom(any(), any(), any());
  }

  @Test
  @DisplayName("끝 시각 1ms 전까지는 이을 수 있다")
  void linksJustBeforeEnd() {
    slotLinkedTo(null);

    assertThat(
            linkerAt(ENDS_AT.minusMillis(1))
                .link(SLOT.toString(), 3, 10, 11, OttProvider.NETFLIX, NEW_ROOM))
        .isEqualTo(new ScheduleLinkResult(STARTS_AT, null));
  }

  @Test
  @DisplayName("방 요약 복구는 방으로 이어진 편성의 시작 시각을 그대로 받는다")
  void readsScheduledStartsAt() {
    when(slots.startsAtOfRoom(NEW_ROOM)).thenReturn(Optional.of(STARTS_AT));

    assertThat(linkerAt(STARTS_AT).scheduledStartsAt(NEW_ROOM)).contains(STARTS_AT);
    assertThat(linkerAt(STARTS_AT).scheduledStartsAt(OLD_ROOM)).isEmpty();
  }

  @Test
  @DisplayName("회원이 편성 ID를 실으면 방 도메인이 던지는 403 schedule-slot-forbidden")
  void exposesSlotForbidden() {
    ScheduleException forbidden = ScheduleException.slotForbidden();

    assertThat(forbidden.errorCode()).isEqualTo(ScheduleErrorCode.SCHEDULE_SLOT_FORBIDDEN);
    assertThat(forbidden.toProblemDetail().getType().toString())
        .isEqualTo("schedule-slot-forbidden");
    assertThat(forbidden.toProblemDetail().getStatus()).isEqualTo(403);
  }
}
