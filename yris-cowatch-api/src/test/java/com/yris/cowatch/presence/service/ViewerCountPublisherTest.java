package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.room.RoomMember;
import com.yris.cowatch.presence.PresenceTestProperties;
import com.yris.cowatch.presence.repository.MemberDiff;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.presence.repository.VcLockResult;
import com.yris.cowatch.room.service.LobbyViewerCount;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 발행 흐름의 갈래 — 잠금 BUSY, 변화분 ABSENT·UNCHANGED·CHANGED, 발행 직전 버전 비교, 방송·로비 실패, 본문 조립. 저장소·버스·로비는 대역이다.
 */
class ViewerCountPublisherTest {

  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final String SCORE = "1790000001000";
  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID JOINED = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final UUID UNNAMED = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final UUID LEFT = UUID.fromString("00000000-0000-7000-8000-000000000004");

  private final PresenceRedisRepository repository = mock(PresenceRedisRepository.class);
  private final LocalSessionRegistry registry = mock(LocalSessionRegistry.class);
  private final RoomEventBus events = mock(RoomEventBus.class);
  private final LobbyViewerCount lobby = mock(LobbyViewerCount.class);
  private final DisplayNameResolver names = mock(DisplayNameResolver.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private ViewerCountPublisher publisher;

  @BeforeEach
  void create() {
    when(registry.instanceId()).thenReturn("cw-000000000001");
    when(repository.viewerCountLock(eq(ROOM), anyString(), any()))
        .thenReturn(VcLockResult.ACQUIRED);
    when(names.resolve(anyString(), any()))
        .thenReturn(
            Map.of(
                JOINED, new com.yris.cowatch.common.profile.DisplayName(JOINED, "영표", "000412")));
    publisher =
        new ViewerCountPublisher(
            repository,
            registry,
            events,
            lobby,
            names,
            new PresenceMetrics(meters),
            PresenceTestProperties.defaults(),
            Clock.fixed(Instant.ofEpochMilli(1_790_000_001_000L), ZoneOffset.UTC));
  }

  private void diff(MemberDiff.Outcome outcome, long version, List<UUID> joined) {
    diff(outcome, version, joined, null);
  }

  private void diff(
      MemberDiff.Outcome outcome, long version, List<UUID> joined, Instant closingAt) {
    when(repository.memberDiff(eq(ROOM), any()))
        .thenReturn(new MemberDiff(outcome, version, 3, HOST, 1, joined, List.of(LEFT), closingAt));
  }

  private double counter(String name, String... tags) {
    var counter = meters.find(name).tags(tags).counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  @DisplayName("잠금을 못 잡으면 busy로 끝내고 변화분을 읽지 않는다")
  void stopsWhenLockIsBusy() {
    when(repository.viewerCountLock(eq(ROOM), anyString(), any())).thenReturn(VcLockResult.BUSY);

    assertThat(publisher.processDue(ROOM, SCORE)).isEqualTo("busy");

    verify(repository, never()).memberDiff(anyString(), any());
    verifyNoInteractions(events, lobby);
  }

  @Test
  @DisplayName("방 상태가 없으면 읽은 점수로 원소를 지우고 absent로 센다")
  void removesTimerOfEndedRoom() {
    diff(MemberDiff.Outcome.ABSENT, 0, List.of());

    assertThat(publisher.processDue(ROOM, SCORE)).isEqualTo("absent");

    verify(repository).timerDone(TimerKind.VC, ROOM, SCORE);
    assertThat(counter("yris.presence.viewer-count.dropped", "reason", "absent")).isEqualTo(1);
    verifyNoInteractions(events, lobby);
  }

  @Test
  @DisplayName("바뀐 것이 없으면 읽은 점수로 원소만 지운다")
  void removesTimerWhenUnchanged() {
    diff(MemberDiff.Outcome.UNCHANGED, 5, List.of());

    assertThat(publisher.processDue(ROOM, SCORE)).isEqualTo("unchanged");

    verify(repository).timerDone(TimerKind.VC, ROOM, SCORE);
    verifyNoInteractions(events, lobby);
  }

  @Test
  @DisplayName("바뀌었으면 들어온 사람 닉네임을 풀어(못 풀면 null, 방장이면 isHost) 방송하고 로비 시청자 수를 고친다")
  void publishesChangeWithResolvedMembers() {
    diff(MemberDiff.Outcome.CHANGED, 6, List.of(JOINED, UNNAMED, HOST));
    when(repository.currentMemberVersion(ROOM)).thenReturn(6L);

    assertThat(publisher.processDue(ROOM, SCORE)).isEqualTo("published");

    verify(events)
        .publish(
            ROOM,
            "room",
            "room.viewer-count",
            new ViewerCountPayload(
                3,
                6,
                HOST,
                1,
                List.of(
                    new RoomMember(JOINED, "영표", "000412", false),
                    new RoomMember(UNNAMED, null, null, false),
                    new RoomMember(HOST, null, null, true)),
                List.of(LEFT),
                null));
    verify(lobby).update(ROOM, 3);
    verify(repository, never()).timerDone(any(), anyString(), anyString());
  }

  @Test
  @DisplayName("빈 방 마감이 걸려 있으면 곧 끝남을 봉투 at과 같은 형식(밀리초까지 UTC)으로 싣는다")
  void publishesClosingAt() {
    diff(MemberDiff.Outcome.CHANGED, 6, List.of(), Instant.ofEpochMilli(1_790_000_061_120L));
    when(repository.currentMemberVersion(ROOM)).thenReturn(6L);

    assertThat(publisher.processDue(ROOM, SCORE)).isEqualTo("published");

    verify(events)
        .publish(
            ROOM,
            "room",
            "room.viewer-count",
            new ViewerCountPayload(
                3,
                6,
                HOST,
                1,
                List.of(),
                List.of(LEFT),
                EventEnvelope.at(Instant.ofEpochMilli(1_790_000_061_120L))));
    assertThat(EventEnvelope.at(Instant.ofEpochMilli(1_790_000_061_120L)))
        .isEqualTo("2026-09-21T14:14:21.120Z");
  }

  @Test
  @DisplayName("발행 직전 목록 버전이 변화분 버전과 다르면 방송·로비 갱신 없이 stale-version으로 센다")
  void dropsWhenVersionMovedBeforePublish() {
    diff(MemberDiff.Outcome.CHANGED, 6, List.of(JOINED));
    when(repository.currentMemberVersion(ROOM)).thenReturn(7L);

    assertThat(publisher.processDue(ROOM, SCORE)).isEqualTo("stale_version");

    verifyNoInteractions(events, lobby);
    assertThat(counter("yris.presence.viewer-count.dropped", "reason", "stale-version"))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("방송이 실패해도 로비 갱신은 하고 실패 지표만 남긴다")
  void updatesLobbyWhenBusFails() {
    diff(MemberDiff.Outcome.CHANGED, 6, List.of());
    when(repository.currentMemberVersion(ROOM)).thenReturn(6L);
    doThrow(new IllegalStateException("bus down"))
        .when(events)
        .publish(anyString(), anyString(), anyString(), any());

    assertThat(publisher.processDue(ROOM, SCORE)).isEqualTo("published");

    verify(lobby).update(ROOM, 3);
    assertThat(counter("yris.presence.viewer-count.failed", "target", "bus")).isEqualTo(1);
    assertThat(counter("yris.presence.viewer-count.published")).isZero();
  }

  @Test
  @DisplayName("로비 갱신이 실패하면 실패 지표만 남기고 방송은 발행으로 센다")
  void countsLobbyFailure() {
    diff(MemberDiff.Outcome.CHANGED, 6, List.of());
    when(repository.currentMemberVersion(ROOM)).thenReturn(6L);
    doThrow(new IllegalStateException("redis down")).when(lobby).update(anyString(), anyLong());

    assertThat(publisher.processDue(ROOM, SCORE)).isEqualTo("published");

    assertThat(counter("yris.presence.viewer-count.failed", "target", "lobby")).isEqualTo(1);
    assertThat(counter("yris.presence.viewer-count.published")).isEqualTo(1);
  }

  @Test
  @DisplayName("들어온 사람이 없으면 닉네임 해소기를 부르지 않는다")
  void skipsNameResolutionWithoutJoined() {
    diff(MemberDiff.Outcome.CHANGED, 6, List.of());
    when(repository.currentMemberVersion(ROOM)).thenReturn(6L);

    publisher.processDue(ROOM, SCORE);

    verify(names, never()).resolve(anyString(), any());
  }

  @Test
  @DisplayName("실행기가 멈춘 동안의 요청은 버린다")
  void ignoresRequestWhileStopped() {
    publisher.request(ROOM);

    verifyNoInteractions(repository);
  }
}
