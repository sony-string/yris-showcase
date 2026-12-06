package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.profile.GuestDirectory;
import com.yris.cowatch.common.realtime.LocalTables;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.presence.PresenceProbes.Published;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.room.controller.external.RoomStubController;
import com.yris.cowatch.room.dto.api.external.request.StubHostRequest;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 유예 만료부터 방송까지 — 정상 위임의 기록·방송·권한, 대체 조작 API 방송과 초기화 뒤 방송, 방송·선점 실패 격리, 순서 뒤집힘·끝난 방, 위임 관측. */
class HostChangeBroadcastIntegrationTest extends PresenceIntegrationTestSupport {

  private static final long GRACE = 60_000;

  @Autowired HostDelegation hostDelegation;
  @Autowired HostChangeBroadcastListener broadcaster;
  @Autowired RoomStubController stub;
  @Autowired ApplicationEventPublisher eventPublisher;
  @Autowired JdbcClient jdbc;
  @Autowired GuestDirectory guestDirectory;

  private ExecutorService side;

  /** 고정 비번방 R2는 끝내 둔다 — 그 방장 U2가 R1의 위임에서 입장 순서 그대로 후보가 되게(다른 열린 방의 방장은 뒤로 밀린다). */
  @BeforeEach
  void prepare() {
    endFixtureR2();
    repository.memberInit(R1, 0);
    side = Executors.newCachedThreadPool();
  }

  @AfterEach
  void stopSide() {
    side.shutdownNow();
    broadcaster.awaitIdle(Duration.ofSeconds(5));
  }

  private void disconnect(String connectionId, UUID userId) {
    LocalTables.disconnect(registry, connectionId);
    presence.onDisconnected(connectionId, userId, Set.of(R1));
  }

  private void hostLeftWithTwoOthers() {
    subscribe("c1", U1, R1);
    subscribe("c2", U2, R1);
    subscribe("c3", U3, R1);
    disconnect("c1", U1);
  }

  private List<HostChangedPayload> hostChanges() {
    assertThat(broadcaster.awaitIdle(Duration.ofSeconds(5))).isTrue();
    return events.ofType(HostChangeBroadcastListener.EVENT_TYPE).stream()
        .map(Published::payload)
        .map(HostChangedPayload.class::cast)
        .toList();
  }

  private static HostChangedPayload payload(UUID host, String nickname, String code, long v) {
    return new HostChangedPayload(
        new com.yris.cowatch.common.profile.DisplayName(host, nickname, code), "GRACE_EXPIRED", v);
  }

  private double broadcast(String result) {
    return counter("yris.presence.host-changed.broadcast", "result", result);
  }

  private List<Map<String, Object>> handoverRows() {
    return jdbc.sql(
            """
            SELECT h.previous_host_uid, h.new_host_uid, h.host_version, h.reason, h.handed_over_at
            FROM room_host_handover h JOIN room r ON r.id = h.room_id WHERE r.room_uid = :uid
            """)
        .param("uid", StubFixtures.R1_UID)
        .query()
        .listOfRows();
  }

  @Nested
  @DisplayName("정상 위임")
  class Delegated {

    @Test
    @DisplayName(
        "유예 만료 스윕이 입장이 이른 U2에게 한 번 넘기고, 위임 기록 한 행·유예 없음·room.host-changed 한 번을 남기며 INFO와 지표를 낸다")
    void delegatesEndToEnd() {
      doNothing().when(publisher).request(anyString());
      hostLeftWithTwoOthers();
      delegation.next.add(hostDelegation::onGraceExpired);
      double delegated = counter("yris.presence.handover", "result", "delegated");
      double connected = counter("yris.presence.handover.previous-host-connected");
      clock.setMillis(T + GRACE + 1);

      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        sweeper.sweepOnce();

        assertThat(logs.events())
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.level()).isEqualTo("INFO");
                  assertThat(event.message()).isEqualTo("presence.handover");
                  assertThat(event.keyValues())
                      .containsEntry("result", "delegated")
                      .containsEntry("tried", 1)
                      .containsEntry("previousHostConnections", 0L)
                      .containsEntry("newHostId", U2)
                      .containsEntry("hostVersion", 1L);
                });
      }

      assertThat(delegation.calls).containsExactly(new GraceExpiry(R1, U1, 0, null));
      assertThat(hash(PresenceRedisKeys.roomInfo(R1)))
          .containsEntry("hostId", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(hash(roomKey(R1, "host-grace"))).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(handoverRows()).hasSize(1));
      assertThat(handoverRows().getFirst())
          .containsEntry("previous_host_uid", U1)
          .containsEntry("new_host_uid", U2)
          .containsEntry("host_version", 1L)
          .containsEntry("reason", "GRACE_EXPIRED")
          .containsEntry("handed_over_at", java.sql.Timestamp.from(at(GRACE + 1)));
      assertThat(hostChanges()).containsExactly(payload(U2, "영표", "000412", 1));
      assertThat(counter("yris.presence.handover", "result", "delegated")).isEqualTo(delegated + 1);
      assertThat(counter("yris.presence.handover.previous-host-connected")).isEqualTo(connected);
    }

    @Test
    @DisplayName("위임 뒤 옛 방장 U1의 방장 확인은 not-host다")
    void formerHostLosesHostRights() {
      doNothing().when(publisher).request(anyString());
      hostLeftWithTwoOthers();

      assertThat(hostDelegation.onGraceExpired(new GraceExpiry(R1, U1, 0, null)))
          .isEqualTo(DelegationOutcome.DELEGATED);

      assertThatThrownBy(() -> roomAccess.requireHost(R1, U1))
          .isInstanceOfSatisfying(
              RoomAccessException.class,
              e -> assertThat(e.errorCode()).isEqualTo(RoomErrorCode.NOT_HOST));
    }

    @Test
    @DisplayName("교체 뒤 위임 완료 스크립트 전에 옛 방장이 다시 접속하면 로그의 부재 방장 접속 수가 1이고 별도 카운터가 오른다")
    void countsPreviousHostReconnectingDuringHandover() throws Exception {
      doNothing().when(publisher).request(anyString());
      hostLeftWithTwoOthers();
      CountDownLatch changed = new CountDownLatch(1);
      CountDownLatch rejoined = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                changed.countDown();
                rejoined.await(5, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .when(repository)
          .handoverComplete(eq(R1), eq(U1), anyLong(), any());
      double connected = counter("yris.presence.handover.previous-host-connected");

      List<CapturedLogs.Event> lines;
      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        Future<DelegationOutcome> outcome =
            side.submit(() -> hostDelegation.onGraceExpired(new GraceExpiry(R1, U1, 0, null)));
        assertThat(changed.await(5, TimeUnit.SECONDS)).isTrue();
        subscribe("c9", U1, R1);
        rejoined.countDown();
        assertThat(outcome.get(5, TimeUnit.SECONDS)).isEqualTo(DelegationOutcome.DELEGATED);
        lines = logs.events();
      }

      assertThat(lines)
          .singleElement()
          .satisfies(
              event -> assertThat(event.keyValues()).containsEntry("previousHostConnections", 1L));
      assertThat(counter("yris.presence.handover.previous-host-connected"))
          .isEqualTo(connected + 1);
    }
  }

  @Nested
  @DisplayName("대체 조작 API")
  class StubHost {

    @Test
    @DisplayName("/stub/rooms/R1/host {U2}는 room.host-changed (U2, 1)을 한 번 내고 위임 기록은 남기지 않는다")
    void broadcastsStubHostChange() {
      stub.host(R1, new StubHostRequest(U2));

      assertThat(hostChanges()).containsExactly(payload(U2, "영표", "000412", 1));
      TestPause.briefly();
      assertThat(handoverRows()).isEmpty();
    }

    @Test
    @DisplayName("/stub/rooms/R1/host {비회원}은 비회원 명부의 이름·식별 코드로 room.host-changed를 낸다")
    void broadcastsGuestHostName() {
      UUID guest = UUID.fromString("00000000-0000-7000-8000-0000000000aa");
      guestDirectory.remember(
          new com.yris.cowatch.common.profile.DisplayName(guest, "졸린고양이", "004213"));
      roomRedis.join(R1, guest, T, true);

      stub.host(R1, new StubHostRequest(guest));

      assertThat(hostChanges()).containsExactly(payload(guest, "졸린고양이", "004213", 1));
    }

    @Test
    @DisplayName("같은 요청을 반복하면 같은 (U2, 1)이 다시 나오지만 선점이 걸러 방송은 늘지 않는다")
    void skipsRepeatedStubHostChange() {
      stub.host(R1, new StubHostRequest(U2));
      assertThat(hostChanges()).hasSize(1);
      double duplicate = broadcast("duplicate");

      stub.host(R1, new StubHostRequest(U2));

      assertThat(hostChanges()).hasSize(1);
      assertThat(broadcast("duplicate")).isEqualTo(duplicate + 1);
    }

    @Test
    @DisplayName("(U2, 1)·(U3, 2)를 알린 뒤 대체 초기화로 R1이 버전 0에서 다시 열려도 (U2, 1)을 한 번 내고 알림 버전을 1로 덮는다")
    void broadcastsAfterReset() {
      stub.host(R1, new StubHostRequest(U2));
      stub.host(R1, new StubHostRequest(U3));
      assertThat(hostChanges()).hasSize(2);
      assertThat(hash(roomKey(R1, "member-version"))).containsEntry("announcedHostVersion", "2");

      stub.reset();
      events.reset();
      double sent = broadcast("sent");
      stub.host(R1, new StubHostRequest(U2));

      assertThat(hostChanges()).containsExactly(payload(U2, "영표", "000412", 1));
      assertThat(broadcast("sent")).isEqualTo(sent + 1);
      assertThat(hash(roomKey(R1, "member-version"))).containsEntry("announcedHostVersion", "1");
    }
  }

  @Nested
  @DisplayName("실패 격리")
  class Failures {

    @Test
    @DisplayName("방 이벤트 발행이 예외여도 방장 교체는 정상으로 돌아오고 failed만 센다")
    void isolatesPublishFailure() {
      events.failing = true;
      double failed = broadcast("failed");

      stub.host(R1, new StubHostRequest(U2));

      assertThat(broadcaster.awaitIdle(Duration.ofSeconds(5))).isTrue();
      assertThat(broadcast("failed")).isEqualTo(failed + 1);
      assertThat(hash(PresenceRedisKeys.roomInfo(R1))).containsEntry("hostId", U2.toString());
    }

    @Test
    @DisplayName("선점 스크립트가 실패하면 방송 없이 WARN을 남기고, 확인 발행이 2초 안에 목록 변화분으로 새 방장과 버전을 싣는다")
    void confirmsHostThroughViewerCountWhenAnnounceFails() {
      doThrow(new QueryTimeoutException("redis down"))
          .doCallRealMethod()
          .when(repository)
          .hostAnnounce(R1, 1);

      try (CapturedLogs logs = CapturedLogs.of(HostChangeBroadcastListener.class)) {
        stub.host(R1, new StubHostRequest(U2));
        assertThat(broadcaster.awaitIdle(Duration.ofSeconds(5))).isTrue();

        assertThat(logs.warnings()).containsExactly("presence.host-changed");
      }
      assertThat(hostChanges()).isEmpty();
      Double confirmAt = timer(TimerKind.VC, R1);
      assertThat(confirmAt).isNotNull().isLessThanOrEqualTo((double) (T + 2000));
      clock.setMillis(confirmAt.longValue());
      sweeper.sweepOnce();

      assertThat(events.ofType(ViewerCountPublisher.EVENT_TYPE))
          .extracting(Published::payload)
          .map(ViewerCountPayload.class::cast)
          .singleElement()
          .satisfies(
              p -> {
                assertThat(p.hostUserId()).isEqualTo(U2);
                assertThat(p.hostVersion()).isEqualTo(1);
              });
    }
  }

  @Nested
  @DisplayName("순서·끝난 방")
  class Ordering {

    @Test
    @DisplayName("(U3, 2) 사건이 먼저, (U2, 1)이 뒤에 처리되면 (U3, 2)만 내고 (U2, 1)은 stale이다")
    void skipsOlderEventAfterNewer() {
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.roomInfo(R1), Map.of("hostId", U3.toString(), "hostVersion", "2"));
      double stale = broadcast("stale");

      eventPublisher.publishEvent(new HostChanged(R1, U3, 2, "GRACE_EXPIRED", clock.instant()));
      eventPublisher.publishEvent(new HostChanged(R1, U2, 1, "GRACE_EXPIRED", clock.instant()));

      assertThat(hostChanges()).containsExactly(payload(U3, "의현", "007781", 2));
      assertThat(broadcast("stale")).isEqualTo(stale + 1);
    }

    @Test
    @DisplayName("방이 끝난 뒤 도착한 방장 변경 사건은 내지 않고 room-absent다")
    void skipsEventForEndedRoom() {
      redis.delete(PresenceRedisKeys.roomInfo(R1));
      double absent = broadcast("room-absent");

      eventPublisher.publishEvent(new HostChanged(R1, U2, 1, "GRACE_EXPIRED", clock.instant()));

      assertThat(hostChanges()).isEmpty();
      assertThat(broadcast("room-absent")).isEqualTo(absent + 1);
    }
  }

  /** 비동기 기록이 (잘못) 들어올 틈을 잠깐 준다 — 들어오지 않음을 볼 때만 쓴다. */
  private static final class TestPause {
    static void briefly() {
      try {
        TimeUnit.MILLISECONDS.sleep(300);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }
}
