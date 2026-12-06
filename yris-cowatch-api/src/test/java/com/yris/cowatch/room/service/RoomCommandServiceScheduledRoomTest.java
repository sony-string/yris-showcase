package com.yris.cowatch.room.service;

import static com.yris.cowatch.room.service.RoomFixtures.HOST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.profile.GuestRoomNaming;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.security.JoinCodeHasher;
import com.yris.cowatch.common.stub.FixedCatalogClient;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.room.dto.interdomain.command.CreateRoomCommand;
import com.yris.cowatch.room.entity.Room;
import com.yris.cowatch.room.moderation.RoomTitleModerator;
import com.yris.cowatch.room.moderation.Verdict;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.repository.RoomSummary;
import com.yris.cowatch.room.repository.SummaryPatch;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.QueryTimeoutException;

/**
 * 편성 방 생성의 호출 스레드 판정 — 편성 방(시스템 계정 + 편성 ID)은 방장 방 수 미리 확인을 건너뛰고, 편성이 새 방으로 옮겨 가면 Redis 생성 뒤 옛 방 요약의
 * 편성 시작 시각을 지운다(편성표 계약 「봇 방과 잇기」). 저장 트랜잭션의 다시 세기·Redis 쓰기 자체는 통합 테스트가 본다.
 */
class RoomCommandServiceScheduledRoomTest {

  private static final Instant NOW = Instant.parse("2026-10-28T12:10:00Z");
  private static final Instant STARTS_AT = Instant.parse("2026-10-28T12:00:00Z");
  private static final String SLOT = "0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a";
  private static final UUID OLD_ROOM = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7b");
  private static final String OLD_ROOM_ID = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7b";
  private static final UsageContext SYSTEM = new UsageContext(null, false, null, true);

  private final RoomTitleModerator moderator = mock(RoomTitleModerator.class);
  private final CatalogClient catalog = new FixedCatalogClient();
  private final RoomRedisRepository redis = mock(RoomRedisRepository.class);
  private final RoomRowRepository rows = mock(RoomRowRepository.class);
  private final RoomWriter writer = mock(RoomWriter.class);
  private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
  private final RoomCommandService service =
      new RoomCommandService(
          moderator,
          catalog,
          redis,
          rows,
          writer,
          mock(RoomLookup.class),
          mock(SnapshotAssembler.class),
          events,
          new RoomProperties(
              1,
              50,
              Duration.ofSeconds(10),
              Duration.ofHours(24),
              new RoomProperties.Record(
                  List.of(Duration.ofMillis(200)),
                  Duration.ofSeconds(30),
                  2,
                  1000,
                  Duration.ofSeconds(60),
                  Duration.ofSeconds(20)),
              new RoomProperties.JoinAttempts(0, Duration.ZERO)), // [비공개] 운영 값은 공개 저장소에서 제외
          new SimpleMeterRegistry(),
          Clock.fixed(NOW, ZoneOffset.UTC),
          mock(JoinCodeHasher.class),
          mock(UsageEventRecorder.class),
          mock(GuestRoomNaming.class));

  private static CreateRoomCommand command(UsageContext usage, String slotId) {
    return new CreateRoomCommand(
        HOST, "시계 봇 방", RoomVisibility.PUBLIC, 17, 4127, 4138, null, usage, slotId);
  }

  /** 저장이 편성 시작 시각과 옛 방을 돌려준다. */
  private void insertsScheduled(UUID replacedRoomUid) {
    when(writer.insertPublicRoom(any(), any(), eq(HOST), eq(NOW), eq(SLOT)))
        .thenAnswer(
            invocation ->
                new RoomWriter.Inserted(
                    Room.openPublic(
                        invocation.getArgument(0), invocation.getArgument(1), HOST, NOW),
                    STARTS_AT,
                    replacedRoomUid));
  }

  @BeforeEach
  void passModerationAndLock() {
    when(moderator.check(anyString())).thenReturn(Verdict.passed());
    when(redis.tryCreateLock(eq(HOST), anyString(), any())).thenReturn(true);
  }

  @Test
  @DisplayName("편성 방은 방장 방 수 미리 확인을 건너뛴다 — 이미 열린 방의 방장인 봇도 만들고 요약에 편성 시작 시각을 싣는다")
  void skipsHostLimitForScheduledRoom() {
    when(rows.countLiveHosted(HOST)).thenReturn(1L);
    insertsScheduled(null);

    service.create(command(SYSTEM, SLOT));

    verify(rows, never()).countLiveHosted(any());
    verify(writer)
        .insertPublicRoom(
            any(),
            eq(new Room.RoomSpec("시계 봇 방", 17, 4127, 4138, true)),
            eq(HOST),
            eq(NOW),
            eq(SLOT));
    ArgumentCaptor<RoomSummary> summary = ArgumentCaptor.forClass(RoomSummary.class);
    verify(redis).create(any(), summary.capture(), isNull());
    assertThat(summary.getValue().scheduledStartsAt()).isEqualTo(STARTS_AT);
    verify(redis, never()).clearSummarySchedule(any());
    verify(redis).releaseCreateLock(eq(HOST), anyString());
  }

  @Test
  @DisplayName("편성 ID가 없는 봇 생성은 지금처럼 상한을 센다 — 상한이면 RDS에 쓰지 않고 host-room-limit-reached")
  void keepsHostLimitForBotWithoutSlot() {
    when(rows.countLiveHosted(HOST)).thenReturn(1L);

    assertThatThrownBy(() -> service.create(command(SYSTEM, null)))
        .isInstanceOfSatisfying(
            RoomAccessException.class,
            e -> assertThat(e.errorCode()).isEqualTo(RoomErrorCode.HOST_ROOM_LIMIT_REACHED));

    verify(rows).countLiveHosted(HOST);
    verifyNoInteractions(writer);
    verify(redis).releaseCreateLock(eq(HOST), anyString());
  }

  @Test
  @DisplayName("편성이 옛 방에서 옮겨 왔으면 새 방 Redis 생성 뒤, 사건 발행 전에 옛 방 요약의 편성 시작 시각을 지운다")
  void clearsReplacedRoomAfterRedisCreate() {
    insertsScheduled(OLD_ROOM);
    when(redis.clearSummarySchedule(OLD_ROOM_ID)).thenReturn(SummaryPatch.PATCHED);

    service.create(command(SYSTEM, SLOT));

    InOrder order = inOrder(writer, redis, events);
    order.verify(writer).insertPublicRoom(any(), any(), eq(HOST), eq(NOW), eq(SLOT));
    order.verify(redis).create(any(), any(), isNull());
    order.verify(redis).clearSummarySchedule(OLD_ROOM_ID);
    order.verify(events).publishEvent(any(RoomCreated.class));
    order.verify(redis).releaseCreateLock(eq(HOST), anyString());
  }

  @Test
  @DisplayName("옛 방 요약 지우기가 Redis 오류로 실패해도 새 방 생성은 성공하고 WARN 한 줄만 남긴다")
  void keepsCreationWhenClearFails() {
    insertsScheduled(OLD_ROOM);
    when(redis.clearSummarySchedule(OLD_ROOM_ID))
        .thenThrow(new QueryTimeoutException("redis timeout"));

    try (CapturedLogs logs = CapturedLogs.of(RoomCommandService.class)) {
      service.create(command(SYSTEM, SLOT));

      assertThat(logs.warnings()).containsExactly("room.create.schedule-clear-failed");
      assertThat(logs.events())
          .filteredOn(event -> event.level().equals("WARN"))
          .singleElement()
          .satisfies(
              event ->
                  assertThat(event.keyValues())
                      .containsEntry("replacedRoomId", OLD_ROOM_ID)
                      .containsKey("roomId")
                      .containsKey("cause"));
      assertThat(logs.events())
          .filteredOn(event -> event.message().equals("room.create"))
          .singleElement()
          .satisfies(event -> assertThat(event.keyValues()).containsEntry("result", "CREATED"));
    }
    verify(events).publishEvent(any(RoomCreated.class));
    verify(redis).releaseCreateLock(eq(HOST), anyString());
  }
}
