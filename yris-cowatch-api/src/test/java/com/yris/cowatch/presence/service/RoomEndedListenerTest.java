package com.yris.cowatch.presence.service;

import static com.yris.cowatch.presence.service.RoomCloseTestSupport.ROOM;
import static com.yris.cowatch.presence.service.RoomCloseTestSupport.counter;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.PurgeResult;
import com.yris.cowatch.room.dto.interdomain.result.RoomStatusResult;
import com.yris.cowatch.room.service.RoomQueryService;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisSystemException;

class RoomEndedListenerTest {

  private static final Instant NOW = Instant.parse("2026-09-30T03:00:05Z");
  private static final Instant ENDED_AT = Instant.parse("2026-09-30T03:00:00Z");
  private static final RoomEnded ENDED =
      new RoomEnded(ROOM, "EMPTY_TIMEOUT", ENDED_AT, true, false);

  private final RoomCloseExecutor executor = mock(RoomCloseExecutor.class);
  private final RoomQueryService rooms = mock(RoomQueryService.class);
  private final ControlPublisher control = mock(ControlPublisher.class);
  private final PresenceRedisRepository repository = mock(PresenceRedisRepository.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final RoomEndedListener listener =
      new RoomEndedListener(
          executor,
          rooms,
          control,
          repository,
          new RoomCloseMetrics(meters),
          Clock.fixed(NOW, ZoneOffset.UTC));

  private final Logger logger = (Logger) LoggerFactory.getLogger(RoomEndedListener.class);
  private Level level;

  @BeforeEach
  void debugLevel() {
    level = logger.getLevel();
    logger.setLevel(Level.DEBUG);
  }

  @AfterEach
  void restoreLevel() {
    logger.setLevel(level);
  }

  private void status(String status) {
    when(rooms.findStatuses(List.of(ROOM))).thenReturn(List.of(new RoomStatusResult(ROOM, status)));
  }

  @Test
  @DisplayName("사건은 발행 스레드에서 처리하지 않고 종료 실행기에 RoomEnded로 넘긴다")
  void handsOverToExecutor() {
    listener.onRoomEnded(ENDED);

    verify(executor).submit(eq("RoomEnded"), eq(ROOM), any(Runnable.class));
    verify(rooms, never()).findStatuses(any());
    verify(control, never()).publishEnd(anyString(), any());
  }

  @Test
  @DisplayName(
      "방 상태를 지운 사건이면 넘기기 전 발행 스레드에서 RDS 사유로 INFO room.close와 ok를 한 번 남긴다 — 실행기가 받지 못해도 남는다")
  void recordsEndOnPublishingThread() {
    try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
      listener.onRoomEnded(new RoomEnded(ROOM, "EPISODE_COMPLETED", ENDED_AT, true, false));

      assertThat(logs.infos()).containsExactly("room.close");
      assertThat(logs.events().getFirst().keyValues())
          .isEqualTo(Map.of("roomId", ROOM, "reason", "EPISODE_COMPLETED"));
    }
    assertThat(
            counter(
                meters, "yris.presence.room.ended", "reason", "EPISODE_COMPLETED", "result", "ok"))
        .isEqualTo(1);
  }

  @ParameterizedTest(name = "봇이 연 방={0}")
  @ValueSource(booleans = {true, false})
  @DisplayName("종료 성공 지표의 bot_room은 종료 사건의 봇이 연 방 값이다")
  void tagsOkWithCreatedBySystem(boolean botRoom) {
    listener.onRoomEnded(new RoomEnded(ROOM, "EMPTY_TIMEOUT", ENDED_AT, true, botRoom));

    assertThat(
            counter(
                meters,
                "yris.presence.room.ended",
                "reason",
                "EMPTY_TIMEOUT",
                "result",
                "ok",
                "bot_room",
                String.valueOf(botRoom)))
        .isEqualTo(1);
    assertThat(meters.find("yris.presence.room.ended").counters()).hasSize(1);
  }

  @Test
  @DisplayName("방 상태를 지우지 않은 사건(다시 부른 끝내기)은 성공으로 기록하지 않고 뒤처리만 넘긴다")
  void doesNotRecordRepeatedEnd() {
    try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
      listener.onRoomEnded(new RoomEnded(ROOM, "EMPTY_TIMEOUT", ENDED_AT, false, false));

      assertThat(logs.infos()).isEmpty();
    }
    verify(executor).submit(eq("RoomEnded"), eq(ROOM), any(Runnable.class));
    assertThat(meters.find("yris.presence.room.ended").counters()).isEmpty();
  }

  @Test
  @DisplayName("세 필드로 낸 사건은 방 상태를 지웠는지 모르는 것으로 보고 성공으로 기록하지 않으며, 뒤처리는 넘긴다")
  void threeFieldEventIsNotRecorded() {
    RoomEnded ended = new RoomEnded(ROOM, "EMPTY_TIMEOUT", ENDED_AT);

    listener.onRoomEnded(ended);

    assertThat(ended.endedNow()).isFalse();
    verify(executor).submit(eq("RoomEnded"), eq(ROOM), any(Runnable.class));
    assertThat(meters.find("yris.presence.room.ended").counters()).isEmpty();
  }

  @Test
  @DisplayName("끝난 방이면 봉투를 한 번 만들어 종료 명령을 낸 뒤 키를 지운다 — eventId는 e_와 32자, 시각·사유는 사건 그대로")
  void publishesThenPurges() {
    status("ENDED");
    when(repository.purgeRoom(ROOM)).thenReturn(PurgeResult.PURGED);

    listener.close(ENDED);

    ArgumentCaptor<RoomEndedEnvelope> envelope = ArgumentCaptor.forClass(RoomEndedEnvelope.class);
    InOrder order = inOrder(rooms, control, repository);
    order.verify(rooms).findStatuses(List.of(ROOM));
    order.verify(control).publishEnd(eq(ROOM), envelope.capture());
    order.verify(repository).purgeRoom(ROOM);
    assertThat(envelope.getValue().eventId()).matches("e_[0-9a-f]{32}");
    assertThat(envelope.getValue())
        .extracting(RoomEndedEnvelope::roomId, RoomEndedEnvelope::at, RoomEndedEnvelope::reason)
        .containsExactly(ROOM, ENDED_AT, "EMPTY_TIMEOUT");
  }

  @Test
  @DisplayName("행이 없는 방도 끝난 방으로 보고 발행·청소한다")
  void treatsMissingRowAsEnded() {
    when(rooms.findStatuses(List.of(ROOM))).thenReturn(List.of());

    listener.close(ENDED);

    verify(control).publishEnd(eq(ROOM), any());
    verify(repository).purgeRoom(ROOM);
  }

  @Test
  @DisplayName("다시 읽은 상태가 LIVE면 발행·청소를 건너뛰고 DEBUG만 남긴다")
  void skipsLiveRoom() {
    status("LIVE");

    try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
      listener.close(new RoomEnded(ROOM, "RESET", ENDED_AT, true, false));

      assertThat(logs.events())
          .extracting(CapturedLogs.Event::level, CapturedLogs.Event::message)
          .containsExactly(tuple("DEBUG", "room.close.skipped"));
    }
    verify(control, never()).publishEnd(anyString(), any());
    verify(repository, never()).purgeRoom(anyString());
  }

  @Test
  @DisplayName("상태를 읽지 못하면 발행·청소를 그대로 한다")
  void proceedsWhenRecheckFails() {
    when(rooms.findStatuses(List.of(ROOM)))
        .thenThrow(new DataAccessResourceFailureException("rds down"));

    listener.close(ENDED);

    verify(control).publishEnd(eq(ROOM), any());
    verify(repository).purgeRoom(ROOM);
  }

  @Test
  @DisplayName("발행이 실패하면 ERROR와 publish.failed를 남기고 다시 내지 않으며, 청소는 한다")
  void purgesEvenIfPublishFails() {
    status("ENDED");
    doThrow(new IllegalStateException("broker unavailable"))
        .when(control)
        .publishEnd(eq(ROOM), any());

    try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
      listener.close(ENDED);

      assertThat(logs.errors()).containsExactly("room.close.publish.failed");
    }
    verify(control).publishEnd(eq(ROOM), any());
    verify(repository).purgeRoom(ROOM);
    assertThat(counter(meters, "yris.presence.room-ended.publish.failed")).isEqualTo(1);
  }

  @Test
  @DisplayName("청소가 실패하면 ERROR와 purge.failed를 남긴다")
  void recordsPurgeFailure() {
    status("ENDED");
    when(repository.purgeRoom(ROOM))
        .thenThrow(new RedisSystemException("down", new IllegalStateException()));

    try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
      listener.close(ENDED);

      assertThat(logs.errors()).containsExactly("room.close.purge.failed");
    }
    assertThat(counter(meters, "yris.presence.room-ended.purge.failed")).isEqualTo(1);
  }

  @Test
  @DisplayName("252 방 상태가 남아 청소를 건너뛰면 DEBUG다")
  void debugsSkippedPurge() {
    status("ENDED");
    when(repository.purgeRoom(ROOM)).thenReturn(PurgeResult.SKIPPED);

    try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
      listener.close(ENDED);

      assertThat(logs.events())
          .extracting(CapturedLogs.Event::message)
          .containsExactly("room.close.purge.skipped");
      assertThat(logs.warnings()).isEmpty();
      assertThat(logs.errors()).isEmpty();
    }
  }
}
