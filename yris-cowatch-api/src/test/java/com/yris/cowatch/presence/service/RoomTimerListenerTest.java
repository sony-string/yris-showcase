package com.yris.cowatch.presence.service;

import static com.yris.cowatch.presence.service.RoomCloseTestSupport.ROOM;
import static com.yris.cowatch.presence.service.RoomCloseTestSupport.counter;
import static com.yris.cowatch.presence.service.RoomCloseTestSupport.room;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.presence.repository.EnsureResult;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisSystemException;

class RoomTimerListenerTest {

  private static final Instant AT = Instant.parse("2026-09-30T03:00:00Z");

  private final PresenceRedisRepository repository = mock(PresenceRedisRepository.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final RoomTimerListener listener =
      new RoomTimerListener(repository, new RoomCloseMetrics(meters), new PresenceMetrics(meters));

  @Test
  @DisplayName("새 방 사건을 받으면 사건 시각을 기준으로 새 방의 타이머를 한 번 확인하고, 건 유예를 cause=created로 센다")
  void ensuresTimersAtEventTime() {
    when(repository.ensureTimersForCreatedRoom(ROOM, AT))
        .thenReturn(new EnsureResult(false, true, true));

    listener.onRoomCreated(new RoomCreated(room(ROOM, RoomStatus.LIVE), AT, false));

    verify(repository).ensureTimersForCreatedRoom(ROOM, AT);
    assertThat(meters.counter("yris.presence.grace.started", "cause", "created").count())
        .isEqualTo(1);
  }

  @Test
  @DisplayName("타이머를 걸지 못하면 예외를 삼키고 ERROR 한 줄과 room-created.timer.failed를 남긴다")
  void swallowsFailureWithErrorAndMetric() {
    when(repository.ensureTimersForCreatedRoom(anyString(), any()))
        .thenThrow(new RedisSystemException("down", new IllegalStateException()));

    try (CapturedLogs logs = CapturedLogs.of(RoomTimerListener.class)) {
      assertThatCode(
              () -> listener.onRoomCreated(new RoomCreated(room(ROOM, RoomStatus.LIVE), AT, false)))
          .doesNotThrowAnyException();

      assertThat(logs.errors()).containsExactly("room.created.timer.failed");
      assertThat(logs.events().getFirst().keyValues()).containsOnlyKeys("roomId");
    }
    assertThat(counter(meters, "yris.presence.room-created.timer.failed")).isEqualTo(1);
  }
}
