package com.yris.cowatch.presence.service;

import static com.yris.cowatch.presence.service.RoomCloseTestSupport.ROOM;
import static com.yris.cowatch.presence.service.RoomCloseTestSupport.counter;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.PurgeResult;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisSystemException;

class EmptyRoomCloserTest {

  private final RoomLifecycle lifecycle = mock(RoomLifecycle.class);
  private final PresenceRedisRepository repository = mock(PresenceRedisRepository.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final EmptyRoomCloser closer =
      new EmptyRoomCloser(lifecycle, repository, new RoomCloseMetrics(meters));

  @BeforeEach
  void endsNow() {
    when(lifecycle.end(ROOM, "EMPTY_TIMEOUT")).thenReturn(true);
  }

  private double ended(String result) {
    return counter(meters, "yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", result);
  }

  @Test
  @DisplayName("끝내기가 방 상태를 지우면 EMPTY_TIMEOUT으로 한 번 부르고 ENDED — 성공 기록은 종료 사건을 받는 쪽 몫이라 여기서는 남기지 않는다")
  void endsRoom() {
    try (CapturedLogs logs = CapturedLogs.of(EmptyRoomCloser.class)) {
      assertThat(closer.onEmptyExpired(ROOM)).isEqualTo(EmptyRoomOutcome.ENDED);

      assertThat(logs.events()).isEmpty();
    }
    verify(lifecycle, times(1)).end(ROOM, "EMPTY_TIMEOUT");
    verify(repository, never()).purgeRoom(anyString());
    assertThat(meters.find("yris.presence.room.ended").counters()).isEmpty();
  }

  @Test
  @DisplayName("방이 없으면 접속 상태 키를 지우고 ROOM_GONE, gone을 남긴다")
  void purgesWhenRoomGone() {
    doThrow(new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND))
        .when(lifecycle)
        .end(ROOM, "EMPTY_TIMEOUT");
    when(repository.purgeRoom(ROOM)).thenReturn(PurgeResult.PURGED);

    assertThat(closer.onEmptyExpired(ROOM)).isEqualTo(EmptyRoomOutcome.ROOM_GONE);

    verify(repository).purgeRoom(ROOM);
    assertThat(ended("gone")).isEqualTo(1);
  }

  @Test
  @DisplayName("끝내기가 그 밖의 예외면 기다리거나 다시 하지 않고 WARN 한 줄 뒤 RETRY, error를 남긴다")
  void retriesOnOtherFailure() {
    doThrow(new DataAccessResourceFailureException("rds down"))
        .when(lifecycle)
        .end(ROOM, "EMPTY_TIMEOUT");

    try (CapturedLogs logs = CapturedLogs.of(EmptyRoomCloser.class)) {
      assertThat(closer.onEmptyExpired(ROOM)).isEqualTo(EmptyRoomOutcome.RETRY);

      assertThat(logs.warnings()).containsExactly("room.close.failed");
      assertThat(logs.events().getFirst().keyValues())
          .containsOnlyKeys("roomId", "reason", "error");
    }
    verify(lifecycle, times(1)).end(ROOM, "EMPTY_TIMEOUT");
    verify(repository, never()).purgeRoom(anyString());
    assertThat(ended("error")).isEqualTo(1);
  }

  @Test
  @DisplayName("방 없음 밖의 방 오류도 RETRY다 — 청소하지 않는다")
  void retriesOnOtherRoomError() {
    doThrow(new RoomAccessException(RoomErrorCode.ROOM_ENDED))
        .when(lifecycle)
        .end(ROOM, "EMPTY_TIMEOUT");

    assertThat(closer.onEmptyExpired(ROOM)).isEqualTo(EmptyRoomOutcome.RETRY);
    verify(repository, never()).purgeRoom(anyString());
  }

  @Test
  @DisplayName("없는 방의 키를 지우지 못하면 RETRY다 — 다음 스윕이 다시 부른다")
  void retriesWhenPurgeFails() {
    doThrow(new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND))
        .when(lifecycle)
        .end(ROOM, "EMPTY_TIMEOUT");
    when(repository.purgeRoom(ROOM))
        .thenThrow(new RedisSystemException("down", new IllegalStateException()));

    assertThat(closer.onEmptyExpired(ROOM)).isEqualTo(EmptyRoomOutcome.RETRY);
    assertThat(ended("error")).isEqualTo(1);
    assertThat(ended("gone")).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"already-ended", "gone", "error"})
  @DisplayName(
      "FDH-336 케이스 34 — 봇이 연 방이어도 already-ended·gone·error는 방 값을 모르므로 bot_room=false로 센다"
          + " (yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md §4)")
  void tagsUnknownRoomResultsAsMemberRoom(String result) {
    switch (result) {
      case "already-ended" -> when(lifecycle.end(ROOM, "EMPTY_TIMEOUT")).thenReturn(false);
      case "gone" -> {
        doThrow(new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND))
            .when(lifecycle)
            .end(ROOM, "EMPTY_TIMEOUT");
        when(repository.purgeRoom(ROOM)).thenReturn(PurgeResult.PURGED);
      }
      default ->
          doThrow(new DataAccessResourceFailureException("rds down"))
              .when(lifecycle)
              .end(ROOM, "EMPTY_TIMEOUT");
    }

    closer.onEmptyExpired(ROOM);

    assertThat(botRoom(result, "false")).isEqualTo(1);
    assertThat(botRoom(result, "true")).isZero();
  }

  private double botRoom(String result, String botRoom) {
    return counter(
        meters,
        "yris.presence.room.ended",
        "reason",
        "EMPTY_TIMEOUT",
        "result",
        result,
        "bot_room",
        botRoom);
  }

  @Test
  @DisplayName("방 상태를 지운 것이 다른 호출이면 ENDED로 원소는 지우되 성공으로 기록하지 않고 already-ended만 센다")
  void doesNotRecordWhenAlreadyEnded() {
    when(lifecycle.end(ROOM, "EMPTY_TIMEOUT")).thenReturn(false);

    try (CapturedLogs logs = CapturedLogs.of(EmptyRoomCloser.class)) {
      assertThat(closer.onEmptyExpired(ROOM)).isEqualTo(EmptyRoomOutcome.ENDED);

      assertThat(logs.infos()).isEmpty();
    }
    assertThat(ended("ok")).isZero();
    assertThat(ended("already-ended")).isEqualTo(1);
  }
}
