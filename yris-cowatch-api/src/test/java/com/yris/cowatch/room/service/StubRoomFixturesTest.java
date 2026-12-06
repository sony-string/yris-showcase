package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.room.RoomCloseDrain;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.repository.RoomFixtureRepository;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 대체 구현 초기화가 기록 실행기·종료 뒤처리를 기다리다 한도를 넘긴 경우. */
class StubRoomFixturesTest {

  private static final Instant NOW = Instant.parse("2026-09-30T01:00:00Z");

  private final RoomFixtureRepository fixtures = mock(RoomFixtureRepository.class);
  private final RoomRecordDispatcher records = mock(RoomRecordDispatcher.class);
  private final RoomLifecycle lifecycle = mock(RoomLifecycle.class);
  private final RoomCloseDrain closeDrain = mock(RoomCloseDrain.class);
  private final StubRoomFixtures stub =
      new StubRoomFixtures(
          fixtures,
          lifecycle,
          records,
          mock(RoomRedisRepository.class),
          new StaticListableBeanFactory(Map.of("closeDrain", closeDrain))
              .getBeanProvider(RoomCloseDrain.class),
          Clock.fixed(NOW, ZoneOffset.UTC));

  @BeforeEach
  void runPausedWorkInline() {
    doAnswer(
            invocation -> {
              invocation.<Runnable>getArgument(0).run();
              return null;
            })
        .when(records)
        .runWithFlushPaused(any());
    when(records.awaitIdle(StubRoomFixtures.RECORD_WAIT)).thenReturn(true);
    when(closeDrain.awaitIdle(StubRoomFixtures.CLOSE_WAIT)).thenReturn(true);
  }

  @Test
  @DisplayName("기록 실행기가 한도 안에 비지 않으면 WARN을 남기고 보류 정리·재적재를 이어 간다")
  void warnsAndContinuesWhenRecordsBusy() {
    when(records.awaitIdle(StubRoomFixtures.RECORD_WAIT)).thenReturn(false);
    when(fixtures.liveRoomUids()).thenReturn(List.of());

    try (CapturedLogs logs = CapturedLogs.of(StubRoomFixtures.class)) {
      stub.reset();

      assertThat(logs.warnings())
          .containsExactly("stub reset proceeding while room records are still being written");
    }
    verify(records).discardPending(List.of(StubFixtures.R1, StubFixtures.R2, StubFixtures.R3));
    verify(fixtures).insert(NOW);
  }

  @Test
  @DisplayName("열린 방을 끝낸 뒤 종료 뒤처리가 빌 때까지 기다리고 나서 고정 방 행을 지우고 다시 넣는다")
  void waitsForCloseFollowUpsBeforeReinserting() {
    UUID live = UUID.fromString("0192a000-0000-7000-8000-000000000001");
    when(fixtures.liveRoomUids()).thenReturn(List.of(live));

    stub.reset();

    InOrder order = inOrder(lifecycle, closeDrain, fixtures);
    order.verify(lifecycle).end(RoomIds.of(live), "RESET");
    order.verify(closeDrain).awaitIdle(StubRoomFixtures.CLOSE_WAIT);
    order.verify(fixtures).delete();
    order.verify(fixtures).insert(NOW);
  }

  @Test
  @DisplayName("종료 뒤처리가 한도 안에 비지 않으면 WARN을 남기고 재적재를 이어 간다")
  void warnsAndContinuesWhenCloseFollowUpsBusy() {
    when(closeDrain.awaitIdle(StubRoomFixtures.CLOSE_WAIT)).thenReturn(false);
    when(fixtures.liveRoomUids()).thenReturn(List.of());

    try (CapturedLogs logs = CapturedLogs.of(StubRoomFixtures.class)) {
      stub.reset();

      assertThat(logs.warnings())
          .containsExactly("stub reset proceeding while room close follow-ups are still running");
    }
    verify(fixtures).insert(NOW);
  }
}
