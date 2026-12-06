package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.presence.PresenceTestProperties;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.AnnounceResult;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.QueryTimeoutException;

/** 방장 변경 방송 — 닉네임 해소, 선점 결과별 발행 여부, 발행·선점 실패와 대기열 거절의 격리. 저장소·해소기·버스는 대역이다. */
class HostChangeBroadcastListenerTest {

  private static final String R1 = "r_00000000000070008000000000000101";
  private static final UUID U2 = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final HostChanged CHANGED =
      new HostChanged(R1, U2, 1, "GRACE_EXPIRED", Instant.parse("2026-09-30T12:01:05Z"));

  private final DisplayNameResolver names = mock(DisplayNameResolver.class);
  private final PresenceRedisRepository repository = mock(PresenceRedisRepository.class);
  private final RoomEventBus events = mock(RoomEventBus.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private HostChangeBroadcastListener listener;

  private HostChangeBroadcastListener create(PresenceProperties properties) {
    return new HostChangeBroadcastListener(
        names, repository, events, new PresenceMetrics(meters), properties);
  }

  @BeforeEach
  void start() {
    when(repository.hostAnnounce(R1, 1)).thenReturn(AnnounceResult.ANNOUNCE);
    when(names.resolve(anyString(), eq(Set.of(U2))))
        .thenReturn(
            Map.of(U2, new com.yris.cowatch.common.profile.DisplayName(U2, "영표", "000412")));
    listener = create(PresenceTestProperties.defaults());
    listener.start();
  }

  @AfterEach
  void stop() {
    listener.stop();
  }

  private void deliver(HostChanged changed) {
    listener.onHostChanged(changed);
    assertThat(listener.awaitIdle(Duration.ofSeconds(5))).isTrue();
  }

  private double counter(String result) {
    var counter =
        meters.find("yris.presence.host-changed.broadcast").tags("result", result).counter();
    return counter == null ? 0 : counter.count();
  }

  private static HostChangedPayload payload(String nickname, String nicknameCode) {
    return new HostChangedPayload(
        new com.yris.cowatch.common.profile.DisplayName(U2, nickname, nicknameCode),
        "GRACE_EXPIRED",
        1);
  }

  @Test
  @DisplayName("선점이 ANNOUNCE면 새 방장 닉네임을 실어 방 토픽에 room.host-changed를 한 번 내고 sent로 센다")
  void publishesResolvedNickname() {
    deliver(CHANGED);

    verify(events, times(1)).publish(R1, "room", "room.host-changed", payload("영표", "000412"));
    assertThat(counter("sent")).isEqualTo(1);
  }

  @Test
  @DisplayName("해소 결과에 새 방장이 없으면 두 닉네임 칸을 null로 두고 한 번 낸다")
  void publishesWithoutNicknameWhenUnresolved() {
    when(names.resolve(anyString(), eq(Set.of(U2)))).thenReturn(Map.of());

    deliver(CHANGED);

    verify(events, times(1)).publish(R1, "room", "room.host-changed", payload(null, null));
  }

  @Test
  @DisplayName("닉네임 해소기가 장애면 두 닉네임 칸을 null로 두고 한 번 낸다")
  void publishesWithoutNicknameWhenResolverFails() {
    when(names.resolve(anyString(), any())).thenThrow(new IllegalStateException("core down"));

    deliver(CHANGED);

    verify(events, times(1)).publish(R1, "room", "room.host-changed", payload(null, null));
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({"DUPLICATE, duplicate", "STALE, stale", "ROOM_ABSENT, room-absent"})
  @DisplayName("선점이 알리지 말라고 하면 내지 않고 그 결과로 센다")
  void skipsWhenNotAnnounced(AnnounceResult announce, String result) {
    when(repository.hostAnnounce(R1, 1)).thenReturn(announce);

    deliver(CHANGED);

    verify(events, never()).publish(anyString(), anyString(), anyString(), any());
    assertThat(counter(result)).isEqualTo(1);
  }

  @Test
  @DisplayName("선점 스크립트가 실패하면 내지 않고 WARN과 failed를 남긴다")
  void skipsWhenAnnounceFails() {
    when(repository.hostAnnounce(R1, 1)).thenThrow(new QueryTimeoutException("redis down"));

    try (CapturedLogs logs = CapturedLogs.of(HostChangeBroadcastListener.class)) {
      deliver(CHANGED);

      assertThat(logs.warnings()).containsExactly("presence.host-changed");
    }
    verify(events, never()).publish(anyString(), anyString(), anyString(), any());
    assertThat(counter("failed")).isEqualTo(1);
  }

  @Test
  @DisplayName("발행이 예외를 던지면 다시 시도하지 않고 WARN과 failed만 남기며 사건을 낸 쪽으로 올리지 않는다")
  void isolatesPublishFailure() {
    doThrow(new IllegalStateException("broker down"))
        .when(events)
        .publish(anyString(), anyString(), anyString(), any());

    try (CapturedLogs logs = CapturedLogs.of(HostChangeBroadcastListener.class)) {
      deliver(CHANGED);

      assertThat(logs.warnings()).containsExactly("presence.host-changed");
    }
    verify(events, times(1)).publish(anyString(), anyString(), anyString(), any());
    assertThat(counter("failed")).isEqualTo(1);
    assertThat(counter("sent")).isZero();
  }

  @Test
  @DisplayName("대기열이 가득 차 실행기가 거절하면 그 사건은 내지 않고 WARN과 rejected를 남긴다")
  void rejectsWhenQueueFull() throws Exception {
    listener.stop();
    PresenceProperties base = PresenceTestProperties.defaults();
    listener =
        create(
            new PresenceProperties(
                base.gracePeriod(),
                base.emptyPeriod(),
                base.sweep(),
                base.retryDelay(),
                base.timerLockTtl(),
                base.heartbeat(),
                base.reserveDelay(),
                base.publish(),
                base.retry(),
                base.deadInstance(),
                base.scheduling(),
                base.handover(),
                new PresenceProperties.HostBroadcast(1)));
    listener.start();
    CountDownLatch resolving = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              resolving.countDown();
              release.await(5, TimeUnit.SECONDS);
              return Map.of();
            })
        .when(names)
        .resolve(anyString(), any());

    try (CapturedLogs logs = CapturedLogs.of(HostChangeBroadcastListener.class)) {
      listener.onHostChanged(CHANGED);
      assertThat(resolving.await(5, TimeUnit.SECONDS)).isTrue();
      listener.onHostChanged(CHANGED);
      listener.onHostChanged(CHANGED);

      assertThat(logs.warnings()).containsExactly("presence.host-changed");
    } finally {
      release.countDown();
    }
    assertThat(listener.awaitIdle(Duration.ofSeconds(5))).isTrue();
    assertThat(counter("rejected")).isEqualTo(1);
    verify(events, times(2)).publish(anyString(), anyString(), anyString(), any());
  }

  @Test
  @DisplayName("멈춘 동안 들어온 사건은 내지 않고 rejected로 세며, 다시 켜면 다시 받는다")
  void rejectsWhileStoppedAndRestarts() {
    listener.stop();

    listener.onHostChanged(CHANGED);
    assertThat(counter("rejected")).isEqualTo(1);
    verify(events, never()).publish(anyString(), anyString(), anyString(), any());

    listener.start();
    deliver(CHANGED);
    verify(events, times(1)).publish(anyString(), anyString(), anyString(), any());
  }
}
