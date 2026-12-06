package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.room.repository.LiveRoomCounts;
import com.yris.cowatch.room.repository.LiveRoomRef;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.repository.RoomSummary;
import com.yris.cowatch.room.repository.SummaryRestore;
import com.yris.cowatch.schedule.service.ScheduleRoomLinker;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisSystemException;

/** 로비 대조 한 회차의 분기 — 잠금, 신규 방 유예, 요약만 되살리기, 단계·방 실패 격리와 잠금 풀기, 꺼진 주기. */
class LobbyReconcilerTest {

  private static final Instant NOW = RoomFixtures.CREATED_AT.plusSeconds(3600);

  private RoomRedisRepository redis;
  private RoomRowRepository rows;
  private RoomRestorer restorer;
  private RoomLifecycle lifecycle;
  private CatalogClient catalog;
  private SyncStateProvider syncStates;
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  @BeforeEach
  void setUp() {
    redis = mock(RoomRedisRepository.class);
    rows = mock(RoomRowRepository.class);
    restorer = mock(RoomRestorer.class);
    lifecycle = mock(RoomLifecycle.class);
    catalog = mock(CatalogClient.class);
    syncStates = mock(SyncStateProvider.class);
    when(redis.tryReconcileLock(anyString(), any())).thenReturn(true);
    when(redis.summaryRoomIds()).thenReturn(Set.of());
    when(redis.sweepOrphans()).thenReturn(List.of());
    when(rows.countLiveBySystem()).thenReturn(new LiveRoomCounts(0, 0));
  }

  private double liveRooms(boolean botRoom) {
    return meters
        .get("yris.lobby.live.rooms")
        .tag("bot_room", String.valueOf(botRoom))
        .gauge()
        .value();
  }

  private LobbyReconciler reconciler(boolean enabled) {
    return new LobbyReconciler(
        redis,
        rows,
        restorer,
        lifecycle,
        catalog,
        syncStates,
        new LobbyProperties(
            24,
            Duration.ofSeconds(30),
            enabled,
            Duration.ofSeconds(30),
            Duration.ofSeconds(5),
            Duration.ofSeconds(60),
            Duration.ofSeconds(10),
            Duration.ofMinutes(1)),
        Clock.fixed(NOW, ZoneOffset.UTC),
        meters,
        mock(ScheduleRoomLinker.class));
  }

  private void liveFor(Duration age) {
    when(rows.findLive())
        .thenReturn(List.of(new LiveRoomRef(RoomFixtures.ROOM_UID, NOW.minus(age))));
    when(rows.find(RoomFixtures.ROOM_UID))
        .thenReturn(Optional.of(RoomFixtures.liveRow(RoomFixtures.HOST, 0)));
  }

  @Test
  @DisplayName(
      "FDH-336 케이스 37 — 다른 인스턴스가 잠금을 쥐면 대조는 하지 않고 열린 방 수 두 값(bot_room true·false)만 RDS 집계로"
          + " 맞춘다")
  void skipsWithoutLock() {
    when(redis.tryReconcileLock(anyString(), any())).thenReturn(false);
    when(rows.countLiveBySystem()).thenReturn(new LiveRoomCounts(1, 3));

    assertThat(reconciler(false).reconcile()).isFalse();

    verify(redis, never()).summaryRoomIds();
    verify(redis, never()).sweepOrphans();
    verify(rows).countLiveBySystem();
    verifyNoMoreInteractions(rows);
    verifyNoInteractions(restorer, lifecycle);
    assertThat(liveRooms(true)).isEqualTo(1);
    assertThat(liveRooms(false)).isEqualTo(3);
  }

  @Test
  @DisplayName("FDH-336 케이스 38 — 잠금을 잡지 못한 회차에 열린 방 수 집계가 실패하면 두 값 모두 직전 값을 두고 WARN을 남긴다")
  void keepsLiveRoomsWhenCountFailsWithoutLock() {
    when(rows.countLiveBySystem()).thenReturn(new LiveRoomCounts(1, 2));
    LobbyReconciler reconciler = reconciler(false);
    reconciler.reconcile();
    when(redis.tryReconcileLock(anyString(), any())).thenReturn(false);
    when(rows.countLiveBySystem()).thenThrow(new QueryTimeoutException("rds down"));

    try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
      assertThat(reconciler.reconcile()).isFalse();

      assertThat(logs.errors()).isEmpty();
      assertThat(logs.warnings()).singleElement().asString().contains("lobby live rooms");
    }
    assertThat(liveRooms(true)).isEqualTo(1);
    assertThat(liveRooms(false)).isEqualTo(2);
  }

  @Test
  @DisplayName("잠금을 잡은 회차의 열린 방 수 단계가 실패하면 두 값 모두 직전 값을 두고 단계 실패로 잠금을 푼다")
  void keepsLiveRoomsWhenStageFails() {
    when(rows.countLiveBySystem()).thenReturn(new LiveRoomCounts(1, 2));
    when(rows.findLive()).thenReturn(List.of());
    LobbyReconciler reconciler = reconciler(false);
    reconciler.reconcile();
    when(rows.countLiveBySystem()).thenThrow(new QueryTimeoutException("rds down"));

    try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
      assertThat(reconciler.reconcile()).isTrue();

      assertThat(logs.errors()).singleElement().asString().contains("stage=live-rooms");
    }
    assertThat(liveRooms(true)).isEqualTo(1);
    assertThat(liveRooms(false)).isEqualTo(2);
    verify(redis).releaseReconcileLock(anyString());
  }

  @Test
  @DisplayName("생성 10초가 안 된 방은 복구하지 않고, 지난 방은 대조를 계기로 복구한다")
  void restoresOnlyAfterGrace() {
    liveFor(Duration.ofSeconds(9));
    reconciler(false).reconcile();
    verifyNoInteractions(restorer);

    liveFor(Duration.ofSeconds(11));
    when(restorer.restore(any(), anyString())).thenReturn(RestoreResult.RESTORED);
    reconciler(false).reconcile();
    verify(restorer).restore(RoomFixtures.liveRow(RoomFixtures.HOST, 0), "reconciler");
  }

  @Test
  @DisplayName("방 상태가 남아 방 복구가 건너뛰면 방 상태로 만든 요약을 되살린다")
  void restoresSummaryFromState() {
    liveFor(Duration.ofMinutes(5));
    when(restorer.restore(any(), anyString())).thenReturn(RestoreResult.SKIPPED);
    when(redis.findState(RoomFixtures.ROOM))
        .thenReturn(Optional.of(RoomFixtures.openState(RoomFixtures.OTHER, 3)));
    when(catalog.findSupportedTitle(17)).thenReturn(Optional.empty());
    when(syncStates.current(RoomFixtures.ROOM)).thenReturn(Optional.empty());
    when(redis.restoreSummary(any(), any())).thenReturn(SummaryRestore.RESTORED);

    try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
      reconciler(false).reconcile();

      assertThat(logs.errors()).singleElement().asString().contains(RoomFixtures.ROOM);
    }
    ArgumentCaptor<RoomSummary> summary = ArgumentCaptor.forClass(RoomSummary.class);
    verify(redis).restoreSummary(any(), summary.capture());
    assertThat(summary.getValue().hostId()).isEqualTo(RoomFixtures.OTHER);
    assertThat(summary.getValue().createdAt()).isEqualTo(RoomFixtures.CREATED_AT);
    assertThat(summary.getValue().nowEpisode())
        .isEqualTo(summary.getValue().episodeRange().start());
  }

  @Test
  @DisplayName("단계가 실패한 회차는 그 단계마다 ERROR를 남기고 잠금을 푼다")
  void releasesLockAfterFailure() {
    when(redis.summaryRoomIds())
        .thenThrow(new RedisSystemException("redis down", new IllegalStateException()));

    try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
      assertThat(reconciler(false).reconcile()).isTrue();

      assertThat(logs.errors())
          .containsExactly(
              "lobby reconcile stage failed — retrying next round stage=read-summary",
              "lobby reconcile stage failed — retrying next round stage=host-resync");
    }
    verify(rows, never()).findLive();
    verify(redis).sweepOrphans();
    verify(rows).countLiveBySystem();
    verify(redis).releaseReconcileLock(anyString());
  }

  @Test
  @DisplayName("성공한 회차는 잠금을 풀지 않는다")
  void keepsLockAfterSuccess() {
    when(rows.findLive()).thenReturn(List.of());

    assertThat(reconciler(false).reconcile()).isTrue();

    verify(redis, never()).releaseReconcileLock(anyString());
  }

  @Test
  @DisplayName("끝난 방 다시 읽기가 실패해도 고아 청소·방장 재동기·열린 방 수는 돈다")
  void continuesAfterCleanupReadFails() {
    when(redis.summaryRoomIds()).thenReturn(Set.of(RoomFixtures.ROOM));
    when(rows.findLive()).thenReturn(List.of());
    when(rows.findEndStates(any())).thenThrow(new IllegalStateException("database down"));

    try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
      reconciler(false).reconcile();

      assertThat(logs.errors()).singleElement().asString().contains("stage=read-ended");
    }
    verify(redis).sweepOrphans();
    verify(redis).resyncSummaryHosts(Set.of(RoomFixtures.ROOM));
    verify(rows).countLiveBySystem();
    verifyNoInteractions(lifecycle);
  }

  @Test
  @DisplayName("방 하나의 복구가 실패하면 그 방만 ERROR로 남기고 다음 방을 복구하며, 잠금은 풀지 않는다")
  void isolatesFailingRoom() {
    UUID broken = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7d");
    when(rows.findLive())
        .thenReturn(
            List.of(
                new LiveRoomRef(broken, NOW.minusSeconds(60)),
                new LiveRoomRef(RoomFixtures.ROOM_UID, NOW.minusSeconds(60))));
    when(rows.find(broken)).thenThrow(new IllegalStateException("row unreadable"));
    when(rows.find(RoomFixtures.ROOM_UID))
        .thenReturn(Optional.of(RoomFixtures.liveRow(RoomFixtures.HOST, 0)));
    when(restorer.restore(any(), anyString())).thenReturn(RestoreResult.RESTORED);

    try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
      reconciler(false).reconcile();

      assertThat(logs.errors())
          .containsExactly(
              "lobby reconcile room failed stage=restore roomId=" + RoomIds.of(broken));
    }
    verify(restorer).restore(RoomFixtures.liveRow(RoomFixtures.HOST, 0), "reconciler");
    verify(redis, never()).releaseReconcileLock(anyString());
  }

  @Test
  @DisplayName("주기가 꺼져 있으면 시작해도 대조를 돌리지 않는다")
  void staysIdleWhenDisabled() {
    LobbyReconciler reconciler = reconciler(false);

    reconciler.start();
    reconciler.stop();

    verify(redis, never()).tryReconcileLock(anyString(), any());
  }
}
