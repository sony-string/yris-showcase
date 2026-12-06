package com.yris.cowatch.presence.service;

import static com.yris.cowatch.presence.service.RoomCloseTestSupport.ROOM;
import static com.yris.cowatch.presence.service.RoomCloseTestSupport.counter;
import static com.yris.cowatch.presence.service.RoomCloseTestSupport.room;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.presence.RoomCloseTestProperties;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;

class EpisodeCompletionListenerTest {

  private static final Instant AT = Instant.parse("2026-09-30T03:10:00Z");

  private final RoomCloseExecutor executor = mock(RoomCloseExecutor.class);
  private final RoomAccess rooms = mock(RoomAccess.class);
  private final RoomLifecycle lifecycle = mock(RoomLifecycle.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final EpisodeCompletionListener listener =
      new EpisodeCompletionListener(
          executor,
          rooms,
          lifecycle,
          new RoomCloseMetrics(meters),
          RoomCloseTestProperties.withRetryDelays(
              List.of(Duration.ofMillis(1), Duration.ofMillis(1), Duration.ofMillis(1))));

  @BeforeEach
  void endsNow() {
    when(lifecycle.end(ROOM, "EPISODE_COMPLETED")).thenReturn(true);
  }

  private static EpisodeCompleted completed(long cowatchEpisodeId) {
    return new EpisodeCompleted(ROOM, new EpisodeRef(cowatchEpisodeId, 2, 12), 7, AT);
  }

  private double result(String result) {
    return counter(meters, "yris.presence.episode-completed", "result", result);
  }

  private void live() {
    when(rooms.find(ROOM)).thenReturn(Optional.of(room(ROOM, RoomStatus.LIVE)));
  }

  @Test
  @DisplayName("사건은 발행 스레드에서 처리하지 않고 종료 실행기에 EpisodeCompleted로 넘긴다")
  void handsOverToExecutor() {
    listener.onEpisodeCompleted(completed(4138));

    verify(executor).submit(eq("EpisodeCompleted"), eq(ROOM), any(Runnable.class));
    verify(rooms, never()).find(anyString());
  }

  @Test
  @DisplayName("열린 방의 끝 회차가 끝나면 EPISODE_COMPLETED로 한 번 끝내고 matched만 센다 — 성공 기록은 종료 사건을 받는 쪽 몫이다")
  void endsOnLastEpisode() {
    live();

    try (CapturedLogs logs = CapturedLogs.of(EpisodeCompletionListener.class)) {
      listener.complete(completed(4138));

      assertThat(logs.infos()).isEmpty();
    }
    verify(lifecycle, times(1)).end(ROOM, "EPISODE_COMPLETED");
    assertThat(result("matched")).isEqualTo(1);
    assertThat(meters.find("yris.presence.room.ended").counters()).isEmpty();
  }

  @Test
  @DisplayName("중간 회차는 끝내지 않고 ignored만 센다")
  void ignoresMiddleEpisode() {
    live();

    listener.complete(completed(4129));

    verify(lifecycle, never()).end(anyString(), anyString());
    assertThat(result("ignored")).isEqualTo(1);
  }

  @Test
  @DisplayName("끝난 방·없는 방은 조회만 하고 끝내지 않는다")
  void ignoresEndedOrMissingRoom() {
    when(rooms.find(ROOM))
        .thenReturn(Optional.of(room(ROOM, RoomStatus.ENDED)))
        .thenReturn(Optional.empty());

    listener.complete(completed(4138));
    listener.complete(completed(4138));

    verify(lifecycle, never()).end(anyString(), anyString());
    assertThat(result("ignored")).isEqualTo(2);
  }

  @Test
  @DisplayName("회차 번호를 모르는 방(작품이 지원 목록에서 빠짐)도 같이보기 회차 ID가 같으면 끝낸다")
  void comparesByCowatchEpisodeIdOnly() {
    RoomSnapshot base = room(ROOM, RoomStatus.LIVE);
    RoomSnapshot unknownNumbers =
        new RoomSnapshot(
            base.roomId(),
            base.title(),
            base.status(),
            base.visibility(),
            base.anime(),
            new EpisodeRange(new EpisodeRef(4127, null, null), new EpisodeRef(4138, null, null)),
            base.host(),
            base.hostVersion(),
            base.viewerCount(),
            base.me(),
            base.createdAt(),
            base.endedAt(),
            null,
            base.sync(),
            base.subscribe(),
            base.members(),
            base.memberVersion());
    when(rooms.find(ROOM)).thenReturn(Optional.of(unknownNumbers));

    listener.complete(new EpisodeCompleted(ROOM, new EpisodeRef(4138, 9, 99), 1, AT));

    verify(lifecycle).end(ROOM, "EPISODE_COMPLETED");
  }

  @Test
  @DisplayName("회차나 방 ID가 null이면 WARN 뒤 무시하고 실행기에 넘기지 않는다")
  void ignoresNullFields() {
    try (CapturedLogs logs = CapturedLogs.of(EpisodeCompletionListener.class)) {
      listener.onEpisodeCompleted(new EpisodeCompleted(ROOM, null, 7, AT));
      listener.onEpisodeCompleted(new EpisodeCompleted(null, new EpisodeRef(4138, 2, 12), 7, AT));

      assertThat(logs.warnings())
          .containsExactly("room.close.episode.invalid", "room.close.episode.invalid");
    }
    verify(executor, never()).submit(anyString(), any(), any());
  }

  @Test
  @DisplayName("조회가 두 번 실패하면 간격을 두고 조회부터 다시 해 셋째에 끝낸다")
  void retriesFromLookup() {
    when(rooms.find(ROOM))
        .thenThrow(new DataAccessResourceFailureException("rds down"))
        .thenThrow(new DataAccessResourceFailureException("rds down"))
        .thenReturn(Optional.of(room(ROOM, RoomStatus.LIVE)));

    listener.complete(completed(4138));

    verify(rooms, times(3)).find(ROOM);
    verify(lifecycle, times(1)).end(ROOM, "EPISODE_COMPLETED");
  }

  @Test
  @DisplayName("끝내기가 방 없음 밖의 예외면 조회부터 다시 한다")
  void retriesFromLookupAfterEndFailure() {
    live();
    // RDS를 끝낸 뒤 Redis 종료에서 실패하면 다시 부른 호출이 방 상태를 지운다 — 그 호출이 끝낸 쪽이다.
    doThrow(new DataAccessResourceFailureException("redis down"))
        .doReturn(true)
        .when(lifecycle)
        .end(ROOM, "EPISODE_COMPLETED");

    listener.complete(completed(4138));

    verify(rooms, times(2)).find(ROOM);
    verify(lifecycle, times(2)).end(ROOM, "EPISODE_COMPLETED");
    assertThat(result("matched")).isEqualTo(1);
  }

  @Test
  @DisplayName("네 번 모두 실패하면 ERROR와 error를 남기고 포기한다 — 끝내지 않는다")
  void givesUpAfterFourAttempts() {
    when(rooms.find(ROOM)).thenThrow(new DataAccessResourceFailureException("rds down"));

    try (CapturedLogs logs = CapturedLogs.of(EpisodeCompletionListener.class)) {
      listener.complete(completed(4138));

      assertThat(logs.errors()).containsExactly("room.close.episode.failed");
    }
    verify(rooms, times(4)).find(ROOM);
    verify(lifecycle, never()).end(anyString(), anyString());
    assertThat(result("error")).isEqualTo(1);
  }

  @Test
  @DisplayName("끝내기가 방 없음이면 다시 하지 않는다")
  void doesNotRetryRoomNotFound() {
    live();
    doThrow(new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND))
        .when(lifecycle)
        .end(ROOM, "EPISODE_COMPLETED");

    listener.complete(completed(4138));

    verify(rooms, times(1)).find(ROOM);
    assertThat(result("ignored")).isEqualTo(1);
    assertThat(result("error")).isZero();
  }

  @Test
  @DisplayName("기다리는 중 실행기가 멈춰 인터럽트되면 더 하지 않고 빠져나온다")
  void stopsOnInterrupt() {
    when(rooms.find(ROOM)).thenThrow(new DataAccessResourceFailureException("rds down"));
    Thread.currentThread().interrupt();
    try {
      listener.complete(completed(4138));

      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
    verify(rooms, times(1)).find(ROOM);
    assertThat(result("error")).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"already-ended", "gone", "error"})
  @DisplayName(
      "FDH-336 케이스 34 — 봇이 연 방이어도 already-ended·gone·error는 방 값을 모르므로 bot_room=false로 센다"
          + " (yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md §4)")
  void tagsUnknownRoomResultsAsMemberRoom(String result) {
    switch (result) {
      case "already-ended" -> {
        live();
        when(lifecycle.end(ROOM, "EPISODE_COMPLETED")).thenReturn(false);
      }
      case "gone" -> {
        live();
        doThrow(new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND))
            .when(lifecycle)
            .end(ROOM, "EPISODE_COMPLETED");
      }
      default ->
          when(rooms.find(ROOM)).thenThrow(new DataAccessResourceFailureException("rds down"));
    }

    listener.complete(completed(4138));

    assertThat(botRoom(result, "false")).isEqualTo(1);
    assertThat(botRoom(result, "true")).isZero();
  }

  private double botRoom(String result, String botRoom) {
    return counter(
        meters,
        "yris.presence.room.ended",
        "reason",
        "EPISODE_COMPLETED",
        "result",
        result,
        "bot_room",
        botRoom);
  }

  @Test
  @DisplayName("방 상태를 지운 것이 다른 호출이면 matched·INFO를 남기지 않고 ignored와 already-ended만 센다")
  void doesNotRecordWhenAlreadyEnded() {
    live();
    when(lifecycle.end(ROOM, "EPISODE_COMPLETED")).thenReturn(false);

    try (CapturedLogs logs = CapturedLogs.of(EpisodeCompletionListener.class)) {
      listener.complete(completed(4138));

      assertThat(logs.infos()).isEmpty();
    }
    assertThat(result("matched")).isZero();
    assertThat(result("ignored")).isEqualTo(1);
    assertThat(
            counter(
                meters,
                "yris.presence.room.ended",
                "reason",
                "EPISODE_COMPLETED",
                "result",
                "already-ended"))
        .isEqualTo(1);
  }
}
