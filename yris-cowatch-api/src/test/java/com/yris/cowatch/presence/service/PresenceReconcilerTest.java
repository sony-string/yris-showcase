package com.yris.cowatch.presence.service;

import static com.yris.cowatch.presence.service.RoomCloseTestSupport.counter;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.calls;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.presence.RoomCloseTestProperties;
import com.yris.cowatch.presence.repository.EnsureResult;
import com.yris.cowatch.presence.repository.OrphanResult;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.PurgeResult;
import com.yris.cowatch.room.dto.interdomain.result.LiveRoomResult;
import com.yris.cowatch.room.dto.interdomain.result.RoomStatusResult;
import com.yris.cowatch.room.service.LobbyViewerCount;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.room.service.RoomQueryService;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisSystemException;

/**
 * 1분 대조의 순서·갈래. 저장소·방 조회·로비는 대역이다.
 *
 * <p>표시 이름의 {@code FDH-344 케이스 n}은 {@code
 * yris-docs/story/fdh-344-확장-없이-채팅-참여/fdh-345-웹-연결-따로-세기/spec.md} §4 케이스 표 번호다.
 */
class PresenceReconcilerTest {

  private static final Instant NOW = Instant.parse("2026-09-30T03:00:00Z");
  private static final String OLD = "r_000000000000700080000000000000a1";
  private static final String NEW = "r_000000000000700080000000000000a2";
  private static final String ENDED = "r_000000000000700080000000000000a3";
  private static final String MISSING = "r_000000000000700080000000000000a4";

  private final PresenceRedisRepository repository = mock(PresenceRedisRepository.class);
  private final RoomQueryService rooms = mock(RoomQueryService.class);
  private final LobbyViewerCount lobby = mock(LobbyViewerCount.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final PresenceReconciler reconciler =
      new PresenceReconciler(
          repository,
          rooms,
          lobby,
          new RoomCloseMetrics(meters),
          new PresenceMetrics(meters),
          RoomCloseTestProperties.defaults(),
          Clock.fixed(NOW, ZoneOffset.UTC));

  @BeforeEach
  void lockAvailable() {
    when(repository.tryLock(eq(PresenceRedisKeys.RECONCILE_LOCK), anyString(), any()))
        .thenReturn(true);
    when(repository.roomIndex()).thenReturn(Set.of());
    when(rooms.listLiveRooms()).thenReturn(List.of());
    when(repository.removeOrphanConns(anyString(), any())).thenReturn(new OrphanResult(false, 0));
    when(repository.removeOrphanWebConns(anyString(), any()))
        .thenReturn(new OrphanResult(false, 0));
    when(repository.ensureTimers(anyString(), any()))
        .thenReturn(new EnsureResult(false, false, false));
    when(repository.purgeRoom(anyString())).thenReturn(PurgeResult.PURGED);
  }

  private static LiveRoomResult live(String roomId, int secondsAgo) {
    return new LiveRoomResult(roomId, NOW.minusSeconds(secondsAgo));
  }

  private double fixed(String kind) {
    return counter(meters, "yris.presence.reconcile.fixed", "kind", kind);
  }

  @Test
  @DisplayName("잠금을 60초 소유 토큰으로 잡고, 못 잡으면 아무것도 읽지 않는다")
  void skipsWithoutLock() {
    when(repository.tryLock(eq(PresenceRedisKeys.RECONCILE_LOCK), anyString(), any()))
        .thenReturn(false);

    assertThat(reconciler.reconcileOnce()).isFalse();

    verify(repository)
        .tryLock(eq(PresenceRedisKeys.RECONCILE_LOCK), anyString(), eq(Duration.ofSeconds(60)));
    verify(repository, never()).roomIndex();
    verify(rooms, never()).listLiveRooms();
  }

  @Test
  @DisplayName("색인 → 열린 방 목록 → 색인에만 있는 방의 상태 순서로 읽는다")
  void readsInOrder() {
    when(repository.roomIndex()).thenReturn(Set.of(OLD, ENDED));
    when(rooms.listLiveRooms()).thenReturn(List.of(live(OLD, 120)));
    when(rooms.findStatuses(any())).thenReturn(List.of(new RoomStatusResult(ENDED, "ENDED")));

    reconciler.reconcileOnce();

    InOrder order = inOrder(repository, rooms);
    order.verify(repository).roomIndex();
    order.verify(rooms).listLiveRooms();
    order.verify(rooms, calls(1)).findStatuses(List.of(ENDED));
  }

  @Test
  @DisplayName("끝난 방·행 없는 방은 그 방 하나를 다시 읽어 여전히 그럴 때만 지우고, 열린 방으로 돌아왔으면 두며, purged를 방 수로 센다")
  void purgesOnlyStillGoneRooms() {
    String back = "r_000000000000700080000000000000a5";
    when(repository.roomIndex()).thenReturn(Set.of(ENDED, MISSING, back));
    when(rooms.findStatuses(any()))
        .thenAnswer(
            invocation -> {
              Collection<String> ids = invocation.getArgument(0);
              if (ids.size() > 1) {
                return List.of(new RoomStatusResult(ENDED, "ENDED"));
              }
              return ids.contains(back)
                  ? List.of(new RoomStatusResult(back, "LIVE"))
                  : ids.contains(ENDED) ? List.of(new RoomStatusResult(ENDED, "ENDED")) : List.of();
            });

    reconciler.reconcileOnce();

    verify(repository).purgeRoom(ENDED);
    verify(repository).purgeRoom(MISSING);
    verify(repository, never()).purgeRoom(back);
    assertThat(fixed("purged")).isEqualTo(2);
  }

  @Test
  @DisplayName("252 방 상태가 남아 청소가 SKIPPED면 purged로 세지 않는다")
  void doesNotCountSkippedPurge() {
    when(repository.roomIndex()).thenReturn(Set.of(ENDED));
    when(rooms.findStatuses(any())).thenReturn(List.of(new RoomStatusResult(ENDED, "ENDED")));
    when(repository.purgeRoom(ENDED)).thenReturn(PurgeResult.SKIPPED);

    reconciler.reconcileOnce();

    assertThat(fixed("purged")).isZero();
  }

  @Test
  @DisplayName("열린 방 중 생성 10초가 지난 방만 주인 없는 쌍 정리 → 타이머 확인 → 로비 시청자 수 순서로 맞춘다")
  void keepsInvariantForOldRoomsInOrder() {
    when(rooms.listLiveRooms()).thenReturn(List.of(live(OLD, 11), live(NEW, 5)));
    when(repository.removeOrphanConns(OLD, NOW)).thenReturn(new OrphanResult(false, 2));
    when(repository.ensureTimers(OLD, NOW)).thenReturn(new EnsureResult(false, true, true));
    when(repository.viewerCount(OLD)).thenReturn(3L);

    try (CapturedLogs logs = CapturedLogs.of(PresenceReconciler.class)) {
      reconciler.reconcileOnce();

      assertThat(logs.events())
          .filteredOn(event -> event.message().equals("presence.orphan"))
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.level()).isEqualTo("INFO");
                assertThat(event.keyValues()).containsOnly(entry("roomId", OLD), entry("pairs", 2));
              });
    }

    InOrder order = inOrder(repository, lobby);
    order.verify(repository).removeOrphanConns(OLD, NOW);
    order.verify(repository).ensureTimers(OLD, NOW);
    order.verify(lobby).update(OLD, 3);
    verify(repository, never()).removeOrphanConns(eq(NEW), any());
    verify(repository, never()).ensureTimers(eq(NEW), any());
    assertThat(fixed("orphan-cleaned")).isEqualTo(1);
    assertThat(fixed("empty-armed")).isEqualTo(1);
    assertThat(fixed("grace-armed")).isEqualTo(1);
    assertThat(counter(meters, "yris.presence.orphan.cleaned")).isEqualTo(2);
    assertThat(counter(meters, "yris.presence.grace.started", "cause", "absent")).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 17 — 주인 없는 쌍 정리 다음 주인 없는 채팅 전용 쌍을 지워 기존 지표·presence.orphan에 더하고, 로비 시청자 수는 확장 연결만 센"
          + " 수가 아니라 두 집계를 합친 접속 조회 값(2)으로 맞춘다")
  void syncsLobbyWithUnionAfterChatOnlyOrphans() {
    when(rooms.listLiveRooms()).thenReturn(List.of(live(OLD, 120)));
    when(repository.removeOrphanWebConns(OLD, NOW)).thenReturn(new OrphanResult(false, 1));
    when(repository.ensureTimers(OLD, NOW)).thenReturn(new EnsureResult(false, false, false));
    when(repository.viewerCount(OLD)).thenReturn(2L);

    try (CapturedLogs logs = CapturedLogs.of(PresenceReconciler.class)) {
      reconciler.reconcileOnce();

      assertThat(logs.events())
          .filteredOn(event -> event.message().equals("presence.orphan"))
          .singleElement()
          .satisfies(
              event ->
                  assertThat(event.keyValues())
                      .containsOnly(entry("roomId", OLD), entry("pairs", 1)));
    }

    InOrder order = inOrder(repository, lobby);
    order.verify(repository).removeOrphanConns(OLD, NOW);
    order.verify(repository).removeOrphanWebConns(OLD, NOW);
    order.verify(repository).ensureTimers(OLD, NOW);
    order.verify(lobby).update(OLD, 2);
    assertThat(fixed("orphan-cleaned")).isEqualTo(1);
    assertThat(counter(meters, "yris.presence.orphan.cleaned")).isEqualTo(1);
  }

  @Test
  @DisplayName("지운 주인 없는 쌍이 없으면 presence.orphan을 남기지 않는다")
  void logsNoOrphanWhenNothingRemoved() {
    when(rooms.listLiveRooms()).thenReturn(List.of(live(OLD, 11)));
    when(repository.removeOrphanConns(OLD, NOW)).thenReturn(new OrphanResult(false, 0));
    when(repository.ensureTimers(OLD, NOW)).thenReturn(new EnsureResult(false, false, false));

    try (CapturedLogs logs = CapturedLogs.of(PresenceReconciler.class)) {
      reconciler.reconcileOnce();

      assertThat(logs.events()).noneMatch(event -> event.message().equals("presence.orphan"));
    }
  }

  @Test
  @DisplayName("252 방 상태가 없는 열린 방은 로비를 부르지 않고 건너뛴다")
  void skipsAbsentRoom() {
    when(rooms.listLiveRooms()).thenReturn(List.of(live(OLD, 120)));
    when(repository.removeOrphanConns(OLD, NOW)).thenReturn(new OrphanResult(true, 0));
    when(repository.ensureTimers(OLD, NOW)).thenReturn(new EnsureResult(true, false, false));

    reconciler.reconcileOnce();

    verify(lobby, never()).update(anyString(), anyLong());
  }

  @Test
  @DisplayName("한 방이 실패하면 그 방만 건너뛰고 나머지를 맞추며, 잠금은 풀지 않고 로그의 실패 수는 1이다")
  void isolatesRoomFailure() {
    String third = "r_000000000000700080000000000000a6";
    when(rooms.listLiveRooms())
        .thenReturn(List.of(live(OLD, 120), live(MISSING, 120), live(third, 120)));
    when(repository.ensureTimers(MISSING, NOW))
        .thenThrow(new RedisSystemException("down", new IllegalStateException()));

    try (CapturedLogs logs = CapturedLogs.of(PresenceReconciler.class)) {
      assertThat(reconciler.reconcileOnce()).isTrue();

      assertThat(logs.events())
          .filteredOn(e -> e.message().equals("room.close.reconcile"))
          .singleElement()
          .satisfies(e -> assertThat(e.keyValues()).containsEntry("failed", 1));
    }
    verify(lobby).update(OLD, 0);
    verify(lobby).update(third, 0);
    verify(repository, never()).releaseLock(anyString(), anyString());
  }

  @Test
  @DisplayName("성공한 회차는 잠금을 풀지 않고, 단계가 실패한 회차만 자기 토큰으로 푼다")
  void releasesOnlyOnStageFailure() {
    assertThat(reconciler.reconcileOnce()).isTrue();
    verify(repository, never()).releaseLock(anyString(), anyString());

    when(rooms.listLiveRooms()).thenThrow(new DataAccessResourceFailureException("rds down"));
    assertThat(reconciler.reconcileOnce()).isTrue();

    verify(repository).releaseLock(eq(PresenceRedisKeys.RECONCILE_LOCK), anyString());
  }

  @Test
  @DisplayName("상태 조회가 실패하면 청소만 건너뛰고 열린 방 맞추기는 한다")
  void skipsPurgeWhenStatusesFail() {
    when(repository.roomIndex()).thenReturn(Set.of(ENDED));
    when(rooms.listLiveRooms()).thenReturn(List.of(live(OLD, 120)));
    when(rooms.findStatuses(any())).thenThrow(new DataAccessResourceFailureException("rds down"));

    reconciler.reconcileOnce();

    verify(repository, never()).purgeRoom(anyString());
    verify(repository).ensureTimers(OLD, NOW);
  }

  @Test
  @DisplayName("색인에만 있는 방이 설정 크기를 넘으면 나눠 상태를 읽는다")
  void readsStatusesInBatches() {
    List<String> indexed = new ArrayList<>();
    for (int i = 0; i < 501; i++) {
      indexed.add("r_%032x".formatted(i));
    }
    when(repository.roomIndex()).thenReturn(Set.copyOf(indexed));
    List<Integer> sizes = new ArrayList<>();
    when(rooms.findStatuses(any()))
        .thenAnswer(
            invocation -> {
              Collection<String> ids = invocation.getArgument(0);
              sizes.add(ids.size());
              return List.of();
            });

    reconciler.reconcileOnce();

    // 나눈 두 번 뒤에 방마다 청소 직전 다시 읽기 한 번씩.
    assertThat(sizes).hasSize(2 + 501).startsWith(500, 1);
  }

  @Test
  @DisplayName("대조는 방을 끝내거나 종료 사건을 내지 않는다 — 쓰는 것은 접속 상태 스크립트와 로비 시청자 수뿐이다")
  void neverEndsRooms() {
    when(repository.roomIndex()).thenReturn(Set.of(ENDED));
    when(rooms.findStatuses(any())).thenReturn(List.of(new RoomStatusResult(ENDED, "ENDED")));
    when(rooms.listLiveRooms()).thenReturn(List.of(live(OLD, 120)));

    reconciler.reconcileOnce();

    // 대조가 가진 의존에는 방 끝내기·사건 발행이 없다 — 생성자가 그것을 보장한다.
    assertThat(PresenceReconciler.class.getDeclaredConstructors()[0].getParameterTypes())
        .doesNotContain(RoomLifecycle.class, ApplicationEventPublisher.class);
  }
}
