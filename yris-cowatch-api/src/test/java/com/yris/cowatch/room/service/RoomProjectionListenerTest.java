package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.syncstate.EpisodeChanged;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 요약 투영 리스너 — 사건 값을 쓰지 않고 정본을 다시 읽어 전용 스레드에서 고친다. */
class RoomProjectionListenerTest {

  private static final String ROOM = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c";
  private static final EpisodeRef EP5 = new EpisodeRef(4131, 2, 5);

  private RoomRedisRepository redis;
  private SyncStateProvider syncStates;
  private RoomProjectionListener listener;

  @BeforeEach
  void setUp() {
    redis = mock(RoomRedisRepository.class);
    syncStates = mock(SyncStateProvider.class);
    listener = new RoomProjectionListener(redis, syncStates);
    listener.start();
  }

  @AfterEach
  void tearDown() {
    listener.stop();
  }

  private static SyncState state(EpisodeRef episode) {
    return new SyncState(episode, false, 0, Instant.EPOCH, 1, null);
  }

  @Test
  @DisplayName("방장이 바뀌었다는 사건은 사건 값 없이 요약 방장 고치기를 부른다")
  void projectsHost() {
    listener.onHostChanged(
        new HostChanged(ROOM, UUID.randomUUID(), 3, "GRACE_EXPIRED", Instant.EPOCH));

    verify(redis, timeout(2_000)).patchSummaryHost(ROOM);
  }

  @Test
  @DisplayName("회차가 바뀌었다는 사건은 동기화 상태의 지금 회차로 고친다 — 사건의 회차는 쓰지 않는다")
  void projectsCurrentEpisode() {
    when(syncStates.current(ROOM)).thenReturn(Optional.of(state(EP5)));

    listener.onEpisodeChanged(
        new EpisodeChanged(ROOM, new EpisodeRef(4127, 2, 1), 2, Instant.EPOCH));

    verify(redis, timeout(2_000)).patchSummaryEpisode(ROOM, EP5);
  }

  @Test
  @DisplayName("동기화 상태가 비어 있으면 쓰지 않는다")
  void skipsEmptySyncState() throws InterruptedException {
    when(syncStates.current(ROOM)).thenReturn(Optional.empty());

    listener.onEpisodeChanged(new EpisodeChanged(ROOM, EP5, 2, Instant.EPOCH));

    verify(syncStates, timeout(2_000)).current(ROOM);
    listener.stop();
    verify(redis, never()).patchSummaryEpisode(any(), any());
  }

  @Test
  @DisplayName("처리가 실패해도 다음 사건을 이어서 처리한다")
  void survivesFailures() {
    when(redis.patchSummaryHost(ROOM)).thenThrow(new IllegalStateException("redis down"));
    when(syncStates.current(ROOM)).thenReturn(Optional.of(state(EP5)));

    listener.onHostChanged(
        new HostChanged(ROOM, UUID.randomUUID(), 3, "GRACE_EXPIRED", Instant.EPOCH));
    listener.onEpisodeChanged(new EpisodeChanged(ROOM, EP5, 2, Instant.EPOCH));

    verify(redis, timeout(2_000)).patchSummaryEpisode(ROOM, EP5);
  }

  @Test
  @DisplayName("멈춘 뒤에는 사건을 받아도 아무것도 하지 않고, 다시 켜면 처리한다")
  void restarts() {
    listener.stop();
    listener.onHostChanged(
        new HostChanged(ROOM, UUID.randomUUID(), 3, "GRACE_EXPIRED", Instant.EPOCH));
    verify(redis, never()).patchSummaryHost(any());
    assertThat(listener.isRunning()).isFalse();

    listener.start();
    listener.onHostChanged(
        new HostChanged(ROOM, UUID.randomUUID(), 4, "GRACE_EXPIRED", Instant.EPOCH));

    verify(redis, timeout(2_000)).patchSummaryHost(ROOM);
  }
}
