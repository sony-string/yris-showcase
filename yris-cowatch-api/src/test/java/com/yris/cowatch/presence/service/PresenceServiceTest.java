package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.profile.GuestRoomNaming;
import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Connection;
import com.yris.cowatch.common.realtime.SessionLifecycleStoppedException;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.presence.PresenceTestProperties;
import com.yris.cowatch.presence.repository.AddResult;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.RemoveResult;
import com.yris.cowatch.presence.repository.WebAddResult;
import com.yris.cowatch.presence.repository.WebRemoveResult;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;

/**
 * 훅의 갈래 — 순간 장애와 그 밖 예외, 재시도 목록, 발행 요청, 정지 표시, 연결 종류. 저장소·로컬 표·발행기는 대역이다. 로컬 표의 연결은 따로 정하지 않으면 확장
 * 연결이다.
 *
 * <p>표시 이름의 {@code FDH-344 케이스 n}은 {@code
 * yris-docs/story/fdh-344-확장-없이-채팅-참여/fdh-345-웹-연결-따로-세기/spec.md} §4 케이스 표 번호다.
 */
class PresenceServiceTest {

  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final String OTHER_ROOM = "r_00000000000070008000000000000104";

  private final PresenceRedisRepository repository = mock(PresenceRedisRepository.class);
  private final LocalSessionRegistry registry = mock(LocalSessionRegistry.class);
  private final ViewerCountPublisher publisher = mock(ViewerCountPublisher.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final UsageEventRecorder usageEvents = mock(UsageEventRecorder.class);
  private final GuestRoomNaming guestRoomNaming = mock(GuestRoomNaming.class);
  private PresenceService service;

  @BeforeEach
  void create() {
    when(registry.instanceId()).thenReturn("cw-000000000001");
    Connection extension = connection(false);
    when(registry.connection(anyString())).thenReturn(Optional.of(extension));
    when(repository.removeWeb(anyString(), anyString(), anyString(), any()))
        .thenReturn(new WebRemoveResult(RemoveResult.Outcome.ABSENT, false));
    service =
        new PresenceService(
            repository,
            registry,
            publisher,
            new PresenceMetrics(meters),
            PresenceTestProperties.defaults(),
            Clock.fixed(Instant.ofEpochMilli(1_790_000_000_000L), ZoneOffset.UTC),
            usageEvents,
            guestRoomNaming);
  }

  private double counter(String name, String... tags) {
    var counter = meters.find(name).tags(tags).counter();
    return counter == null ? 0 : counter.count();
  }

  /** 로컬 표의 연결 하나 — 사용자는 {@link #USER}. */
  private static Connection connection(boolean chatOnly) {
    Connection connection = mock(Connection.class);
    when(connection.userId()).thenReturn(USER);
    when(connection.chatOnly()).thenReturn(chatOnly);
    return connection;
  }

  @Test
  @DisplayName("추가가 순간 장애면 쌍을 재시도 목록에 넣고 같은 예외를 던지며 hook.failed{add, transient}를 센다")
  void queuesTransientAddFailure() {
    QueryTimeoutException timeout = new QueryTimeoutException("timeout");
    when(repository.add(anyString(), anyString(), any(), anyBoolean(), anyString(), any()))
        .thenThrow(timeout);

    assertThatThrownBy(() -> service.onRoomSubscribed("c1", USER, ROOM)).isSameAs(timeout);

    assertThat(service.retryPending()).isEqualTo(1);
    assertThat(counter("yris.presence.hook.failed", "op", "add", "kind", "transient")).isEqualTo(1);
  }

  @Test
  @DisplayName("추가가 순간 장애가 아닌 예외면 목록에 넣지 않고 같은 예외를 던진다")
  void rethrowsOtherAddFailure() {
    RedisSystemException error = new RedisSystemException("ERR", new IllegalStateException());
    when(repository.add(anyString(), anyString(), any(), anyBoolean(), anyString(), any()))
        .thenThrow(error);

    assertThatThrownBy(() -> service.onRoomSubscribed("c1", USER, ROOM)).isSameAs(error);

    assertThat(service.retryPending()).isZero();
  }

  @Test
  @DisplayName("첫 연결이면 발행을 요청하고, 더한 뒤 로컬 표에 쌍이 없으면 그 쌍을 뺀다")
  void requestsPublishAndRechecks() {
    when(repository.add(anyString(), anyString(), any(), anyBoolean(), anyString(), any()))
        .thenReturn(new AddResult(AddResult.Outcome.ADDED, true, 1, false));
    when(repository.remove(anyString(), anyString(), anyString(), any()))
        .thenReturn(new RemoveResult(RemoveResult.Outcome.REMOVED, true, 0, false, true));
    when(registry.hasPair("c1", ROOM)).thenReturn(false);

    service.onRoomSubscribed("c1", USER, ROOM);

    verify(repository).remove(eq(ROOM), eq("c1"), anyString(), any());
    verify(publisher, times(2)).request(ROOM);
  }

  @Test
  @DisplayName("끊김 중 첫 제거가 순간 장애면 그 쌍과 남은 쌍을 모두 목록에 넣고 더 부르지 않으며 예외를 던지지 않는다")
  void queuesRemainingPairsOnTransientRemove() {
    when(repository.remove(anyString(), anyString(), anyString(), any()))
        .thenThrow(new QueryTimeoutException("timeout"));

    service.onDisconnected("c1", USER, new LinkedHashSet<>(List.of(ROOM, OTHER_ROOM)));

    verify(repository, times(1)).remove(anyString(), anyString(), anyString(), any());
    verify(repository, never()).removeWeb(anyString(), anyString(), anyString(), any());
    assertThat(service.retryPending()).isEqualTo(2);
  }

  @Test
  @DisplayName("정지 표시가 켜져 있으면 추가를 부르지 않고 SessionLifecycleStoppedException을 던진다")
  void refusesAddWhileStopping() {
    service.markStopping();

    assertThatThrownBy(() -> service.onRoomSubscribed("c1", USER, ROOM))
        .isInstanceOf(SessionLifecycleStoppedException.class);

    verify(repository, never())
        .add(anyString(), anyString(), any(), anyBoolean(), anyString(), any());
    assertThat(service.retryPending()).isZero();
  }

  @Test
  @DisplayName("재시도가 순간 장애로 멈추면 false를 돌려주고 그 쌍을 남긴다")
  void stopsRetriesOnTransientFailure() {
    when(repository.remove(anyString(), anyString(), anyString(), any()))
        .thenThrow(new QueryTimeoutException("timeout"));
    service.onRoomReleased("c1", USER, ROOM);

    assertThat(service.processRetries()).isFalse();
    assertThat(service.retryPending()).isEqualTo(1);
  }

  @Test
  @DisplayName("재시도가 순간 장애가 아닌 예외면 그 쌍을 목록에서 빼고 계속한다")
  void dropsPairOnOtherRetryFailure() {
    when(repository.remove(anyString(), anyString(), anyString(), any()))
        .thenThrow(new QueryTimeoutException("timeout"))
        .thenThrow(new RedisSystemException("ERR", new IllegalStateException()));
    service.onRoomReleased("c1", USER, ROOM);

    assertThat(service.processRetries()).isTrue();
    assertThat(service.retryPending()).isZero();
  }

  @Test
  @DisplayName("재시도로 맞추는 도중 같은 쌍이 다시 순간 장애로 실패하면 그 새 실패를 잃지 않고, Redis가 돌아온 뒤 제거한다")
  void keepsPairThatFailsAgainWhileRetrying() {
    Connection connection = mock(Connection.class);
    when(connection.userId()).thenReturn(USER);
    AtomicBoolean local = new AtomicBoolean(false);
    when(registry.hasPair("c1", ROOM)).thenAnswer(invocation -> local.get());
    when(registry.connection("c1")).thenReturn(Optional.of(connection));
    AtomicBoolean redisDown = new AtomicBoolean(true);
    when(repository.remove(eq(ROOM), eq("c1"), anyString(), any()))
        .thenAnswer(
            invocation -> {
              if (redisDown.get()) {
                throw new RedisConnectionFailureException("down");
              }
              return new RemoveResult(RemoveResult.Outcome.REMOVED, true, 0, false, false);
            });
    service.onRoomReleased("c1", USER, ROOM);
    local.set(true);
    when(repository.add(eq(ROOM), eq("c1"), eq(USER), anyBoolean(), anyString(), any()))
        .thenAnswer(
            invocation -> {
              local.set(false);
              service.onRoomReleased("c1", USER, ROOM);
              return new AddResult(AddResult.Outcome.EXISTS, false, 1, false);
            });

    assertThat(service.processRetries()).isTrue();
    assertThat(service.retryPending()).isEqualTo(1);

    redisDown.set(false);
    assertThat(service.processRetries()).isTrue();
    assertThat(service.retryPending()).isZero();
    verify(repository, times(1)).add(eq(ROOM), eq("c1"), eq(USER), eq(false), anyString(), any());
  }

  @Test
  @DisplayName("추가가 이미 있던 쌍(EXISTS)이어도 로컬 표에 없으면 뺀다")
  void removesExistingPairMissingFromLocalTable() {
    when(repository.add(anyString(), anyString(), any(), anyBoolean(), anyString(), any()))
        .thenReturn(new AddResult(AddResult.Outcome.EXISTS, false, 1, false));
    when(repository.remove(anyString(), anyString(), anyString(), any()))
        .thenReturn(new RemoveResult(RemoveResult.Outcome.REMOVED, true, 0, false, false));
    when(registry.hasPair("c1", ROOM)).thenReturn(false);

    service.onRoomSubscribed("c1", USER, ROOM);

    verify(repository).remove(eq(ROOM), eq("c1"), anyString(), any());
  }

  @Test
  @DisplayName("재시도가 하나뿐인 쌍을 꺼내 맞추는 도중 다른 쌍이 실패해도 시작 WARN은 한 번이고, 목록을 다 비우면 비움 INFO가 한 번이다")
  void pairsStartedAndClearedAcrossRetry() {
    Connection other = mock(Connection.class);
    when(other.userId()).thenReturn(USER);
    AtomicBoolean redisDown = new AtomicBoolean(true);
    when(repository.remove(anyString(), anyString(), anyString(), any()))
        .thenAnswer(
            invocation -> {
              if (redisDown.get()) {
                throw new RedisConnectionFailureException("down");
              }
              return new RemoveResult(RemoveResult.Outcome.ABSENT, false, 0, false, false);
            });
    when(registry.hasPair(anyString(), anyString())).thenReturn(false);

    try (CapturedLogs logs = CapturedLogs.of(PresenceService.class)) {
      service.onRoomReleased("c1", USER, ROOM);
      doAnswer(
              invocation -> {
                service.onRoomReleased("c2", USER, OTHER_ROOM);
                return false;
              })
          .when(registry)
          .hasPair("c1", ROOM);
      assertThat(service.processRetries()).isFalse();
      doReturn(false).when(registry).hasPair("c1", ROOM);
      redisDown.set(false);
      assertThat(service.processRetries()).isTrue();

      assertThat(service.retryPending()).isZero();
      assertThat(logs.events())
          .filteredOn(event -> event.message().equals("presence.retry"))
          .extracting(event -> event.keyValues().get("state"))
          .containsExactly("started", "cleared");
    }
  }

  @Test
  @DisplayName("비회원 토큰의 확장 연결은 비회원으로 더하고(빈 방을 살리지 않고 방장 후보도 아니다) 그 방 이름의 보관 기한을 다시 건다")
  void addsGuestConnectionAsGuest() {
    Connection guest = connection(false);
    when(guest.guest()).thenReturn(true);
    when(registry.connection("g1")).thenReturn(Optional.of(guest));
    when(registry.hasPair("g1", ROOM)).thenReturn(true);
    when(repository.add(eq(ROOM), eq("g1"), eq(USER), anyBoolean(), anyString(), any()))
        .thenReturn(new AddResult(AddResult.Outcome.ADDED, true, 1, false));

    service.onRoomSubscribed("g1", USER, ROOM);

    verify(repository).add(eq(ROOM), eq("g1"), eq(USER), eq(true), anyString(), any());
    verify(guestRoomNaming).refresh(ROOM, USER);
  }

  @Test
  @DisplayName("회원 연결은 방 이름 보관 기한을 건드리지 않는다")
  void memberConnectionLeavesRoomNames() {
    when(registry.hasPair(anyString(), eq(ROOM))).thenReturn(true);
    when(repository.add(eq(ROOM), eq("c1"), eq(USER), anyBoolean(), anyString(), any()))
        .thenReturn(new AddResult(AddResult.Outcome.ADDED, true, 1, false));

    service.onRoomSubscribed("c1", USER, ROOM);

    verifyNoInteractions(guestRoomNaming);
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 14 — 더할 땐 로컬 표의 연결 종류대로 채팅 전용 연결은 addWeb만, 확장 연결은 add만 부르고, 뺄 땐 두 연결 모두 remove·removeWeb을"
          + " 차례로 불러 제 쪽 결과로 발행을 요청한다")
  void routesPairsByConnectionKind() {
    Connection web = connection(true);
    Connection extension = connection(false);
    when(registry.connection("w1")).thenReturn(Optional.of(web));
    when(registry.connection("e1")).thenReturn(Optional.of(extension));
    when(registry.hasPair(anyString(), eq(ROOM))).thenReturn(true);
    when(repository.addWeb(eq(ROOM), eq("w1"), eq(USER), anyString(), any()))
        .thenReturn(new WebAddResult(AddResult.Outcome.ADDED, true));
    when(repository.add(eq(ROOM), eq("e1"), eq(USER), anyBoolean(), anyString(), any()))
        .thenReturn(new AddResult(AddResult.Outcome.ADDED, true, 1, false));

    service.onRoomSubscribed("w1", USER, ROOM);
    service.onRoomSubscribed("e1", USER, ROOM);

    verify(repository).addWeb(eq(ROOM), eq("w1"), eq(USER), anyString(), any());
    verify(repository).add(eq(ROOM), eq("e1"), eq(USER), eq(false), anyString(), any());
    verify(repository, never()).add(anyString(), eq("w1"), any(), anyBoolean(), anyString(), any());
    verify(repository, never()).addWeb(anyString(), eq("e1"), any(), anyString(), any());
    verify(publisher, times(2)).request(ROOM);

    clearInvocations(repository, publisher);
    when(repository.remove(eq(ROOM), eq("w1"), anyString(), any()))
        .thenReturn(new RemoveResult(RemoveResult.Outcome.ABSENT, false, 1, false, false));
    when(repository.removeWeb(eq(ROOM), eq("w1"), anyString(), any()))
        .thenReturn(new WebRemoveResult(RemoveResult.Outcome.REMOVED, true));
    when(repository.remove(eq(ROOM), eq("e1"), anyString(), any()))
        .thenReturn(new RemoveResult(RemoveResult.Outcome.REMOVED, true, 0, false, true));

    service.onRoomReleased("w1", USER, ROOM);
    verify(publisher, times(1)).request(ROOM);
    service.onDisconnected("e1", USER, Set.of(ROOM));
    verify(publisher, times(2)).request(ROOM);

    InOrder order = inOrder(repository);
    order.verify(repository).remove(eq(ROOM), eq("w1"), anyString(), any());
    order.verify(repository).removeWeb(eq(ROOM), eq("w1"), anyString(), any());
    order.verify(repository).remove(eq(ROOM), eq("e1"), anyString(), any());
    order.verify(repository).removeWeb(eq(ROOM), eq("e1"), anyString(), any());
  }

  @Test
  @DisplayName("FDH-344 케이스 14 — 로컬 표에서 이미 빠진(닫힌) 연결로 쌍을 더하면 저장소를 부르지 않는다")
  void skipsPairOfClosedConnection() {
    when(registry.connection("gone")).thenReturn(Optional.empty());

    service.onRoomSubscribed("gone", USER, ROOM);

    verifyNoInteractions(repository, publisher);
    assertThat(service.retryPending()).isZero();
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 14 — 채팅 전용 연결 해제에서 확장 쪽 제거가 순간 장애가 아닌 예외여도 채팅 전용 쪽은 빼서 발행을 요청하고, 그 쌍은 ERROR 한 줄만"
          + " 남기며 재시도 목록에 넣지 않는다")
  void removesChatOnlySideWhenExtensionSideFails() {
    when(repository.remove(eq(ROOM), eq("w1"), anyString(), any()))
        .thenThrow(new RedisSystemException("ERR", new IllegalStateException()));
    when(repository.removeWeb(eq(ROOM), eq("w1"), anyString(), any()))
        .thenReturn(new WebRemoveResult(RemoveResult.Outcome.REMOVED, true));

    try (CapturedLogs logs = CapturedLogs.of(PresenceService.class)) {
      service.onRoomReleased("w1", USER, ROOM);

      assertThat(logs.events())
          .filteredOn(event -> event.level().equals("ERROR"))
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.message()).isEqualTo("presence.hook.error");
                assertThat(event.keyValues())
                    .containsEntry("op", "remove")
                    .containsEntry("roomId", ROOM);
              });
    }

    verify(repository).removeWeb(eq(ROOM), eq("w1"), anyString(), any());
    verify(publisher).request(ROOM);
    assertThat(service.retryPending()).isZero();
    assertThat(counter("yris.presence.hook.failed", "op", "remove", "kind", "other")).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 14 — 확장 쪽 제거가 순간 장애가 아닌 예외이고 채팅 전용 쪽은 순간 장애면 그 쌍을 재시도 목록에 넣고, 다음 재시도가 채팅 전용 쪽을"
          + " 뺀다")
  void retriesChatOnlySideAfterExtensionSideFails() {
    when(repository.remove(eq(ROOM), eq("w1"), anyString(), any()))
        .thenThrow(new RedisSystemException("ERR", new IllegalStateException()));
    when(repository.removeWeb(eq(ROOM), eq("w1"), anyString(), any()))
        .thenThrow(new QueryTimeoutException("timeout"))
        .thenReturn(new WebRemoveResult(RemoveResult.Outcome.REMOVED, true));

    service.onRoomReleased("w1", USER, ROOM);
    assertThat(service.retryPending()).isEqualTo(1);

    assertThat(service.processRetries()).isTrue();

    assertThat(service.retryPending()).isZero();
    verify(repository, times(2)).removeWeb(eq(ROOM), eq("w1"), anyString(), any());
    verify(publisher).request(ROOM);
  }

  @Test
  @DisplayName("FDH-344 케이스 15 — 채팅 전용 연결의 추가가 순간 장애면 재시도 목록에 넣고, 다음 재시도가 로컬 표의 종류대로 addWeb으로 더한다")
  void retriesChatOnlyAddWithItsKind() {
    Connection web = connection(true);
    when(registry.connection("w1")).thenReturn(Optional.of(web));
    when(registry.hasPair("w1", ROOM)).thenReturn(true);
    when(repository.addWeb(eq(ROOM), eq("w1"), eq(USER), anyString(), any()))
        .thenThrow(new QueryTimeoutException("timeout"))
        .thenReturn(new WebAddResult(AddResult.Outcome.ADDED, true));

    assertThatThrownBy(() -> service.onRoomSubscribed("w1", USER, ROOM))
        .isInstanceOf(QueryTimeoutException.class);
    assertThat(service.retryPending()).isEqualTo(1);

    assertThat(service.processRetries()).isTrue();

    assertThat(service.retryPending()).isZero();
    verify(repository, times(2)).addWeb(eq(ROOM), eq("w1"), eq(USER), anyString(), any());
    verify(repository, never())
        .add(anyString(), anyString(), any(), anyBoolean(), anyString(), any());
    verify(publisher, times(1)).request(ROOM);
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 15 — 채팅 전용 쪽 제거가 순간 장애면 재시도 목록에 넣고, 다음 재시도가 두 쪽을 다시 빼며 확장 쪽은 바뀌지 않는다(ABSENT)")
  void retriesChatOnlyRemoveOnBothSides() {
    when(repository.remove(eq(ROOM), eq("w1"), anyString(), any()))
        .thenReturn(new RemoveResult(RemoveResult.Outcome.ABSENT, false, 0, false, false));
    when(repository.removeWeb(eq(ROOM), eq("w1"), anyString(), any()))
        .thenThrow(new RedisConnectionFailureException("down"))
        .thenReturn(new WebRemoveResult(RemoveResult.Outcome.REMOVED, true));

    service.onRoomReleased("w1", USER, ROOM);
    assertThat(service.retryPending()).isEqualTo(1);

    assertThat(service.processRetries()).isTrue();

    assertThat(service.retryPending()).isZero();
    verify(repository, times(2)).remove(eq(ROOM), eq("w1"), anyString(), any());
    verify(repository, times(2)).removeWeb(eq(ROOM), eq("w1"), anyString(), any());
    assertThat(counter("yris.presence.grace.started", "cause", "absent")).isZero();
    verify(publisher, times(1)).request(ROOM);
  }

  @Nested
  @DisplayName("체류시간(FDH-352)")
  class Dwell {

    private static final Instant NOW = Instant.ofEpochMilli(1_790_000_000_000L);
    private static final UsageContext PERSON = new UsageContext(null, false, "extension", false);

    @BeforeEach
    void absentByDefault() {
      when(repository.remove(anyString(), anyString(), anyString(), any()))
          .thenReturn(new RemoveResult(RemoveResult.Outcome.ABSENT, false, 0, false, false));
    }

    @Test
    @DisplayName("케이스 21 — 마지막 확장 연결이 빠지며 첫 연결 시각이 오면 room_leave를 floor(경과 ms / 1000)초로 남긴다")
    void recordsLeaveOnLastExtension() {
      when(repository.remove(eq(ROOM), eq("e1"), anyString(), eq(NOW)))
          .thenReturn(
              new RemoveResult(
                  RemoveResult.Outcome.REMOVED, true, 0, false, true, NOW.minusMillis(60_999)));

      service.onDisconnected("e1", USER, Set.of(ROOM), PERSON);

      verify(usageEvents).roomLeft(PERSON, 60);
    }

    @Test
    @DisplayName("케이스 22 — 채팅 전용 연결이 마지막으로 빠질 때도 남기고, 시각이 오지 않은 해제는 남기지 않는다")
    void recordsLeaveOnLastChatOnly() {
      when(repository.removeWeb(eq(ROOM), eq("w1"), anyString(), eq(NOW)))
          .thenReturn(new WebRemoveResult(RemoveResult.Outcome.REMOVED, true, null));
      when(repository.removeWeb(eq(ROOM), eq("w2"), anyString(), eq(NOW)))
          .thenReturn(
              new WebRemoveResult(RemoveResult.Outcome.REMOVED, true, NOW.minusSeconds(90)));

      service.onRoomReleased("w1", USER, ROOM, PERSON);
      verifyNoInteractions(usageEvents);
      service.onRoomReleased("w2", USER, ROOM, PERSON);

      verify(usageEvents).roomLeft(PERSON, 90);
    }

    @Test
    @DisplayName("케이스 23 — 시스템 계정 연결이면 첫 연결 시각이 와도 남기지 않는다")
    void skipsSystemAccount() {
      when(repository.remove(eq(ROOM), eq("e1"), anyString(), eq(NOW)))
          .thenReturn(
              new RemoveResult(
                  RemoveResult.Outcome.REMOVED, true, 0, false, true, NOW.minusSeconds(60)));

      service.onDisconnected("e1", USER, Set.of(ROOM), new UsageContext(null, false, null, true));

      verifyNoInteractions(usageEvents);
    }

    @Test
    @DisplayName("케이스 24 — 첫 연결 시각이 없으면 남기지 않는다")
    void skipsWithoutSince() {
      when(repository.remove(eq(ROOM), eq("e1"), anyString(), eq(NOW)))
          .thenReturn(new RemoveResult(RemoveResult.Outcome.REMOVED, true, 0, false, true));

      service.onDisconnected("e1", USER, Set.of(ROOM), PERSON);

      verifyNoInteractions(usageEvents);
    }

    @Test
    @DisplayName("기록 문맥을 모르는 해제(문맥 없는 훅·재시도)는 남기지 않는다")
    void skipsWithoutUsage() {
      when(repository.remove(eq(ROOM), eq("e1"), anyString(), eq(NOW)))
          .thenReturn(
              new RemoveResult(
                  RemoveResult.Outcome.REMOVED, true, 0, false, true, NOW.minusSeconds(60)));

      service.onDisconnected("e1", USER, Set.of(ROOM));

      verifyNoInteractions(usageEvents);
    }
  }
}
