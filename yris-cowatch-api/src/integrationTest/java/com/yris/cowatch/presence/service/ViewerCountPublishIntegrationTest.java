package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.profile.GuestDirectory;
import com.yris.cowatch.common.realtime.LocalTables;
import com.yris.cowatch.common.room.RoomMember;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.presence.PresenceProbes.Published;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.presence.repository.VcLockResult;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 시청자 수 발행 — 2초 묶음·상쇄, 방장 변경, 목록 버전, 로비 갱신, 끝난 방, 발행 서버 사망, 실행기 거절·합치기, 잠금, 나간 사람·닉네임, 실패, 새 방 버전.
 */
class ViewerCountPublishIntegrationTest extends PresenceIntegrationTestSupport {

  private static final String R5 = "r_00000000000070008000000000000105";
  private static final String VIEWERS_ALL = "cowatch:room:lobby:viewers:all";
  private static final Map<UUID, String[]> NAMES =
      Map.of(
          U1, new String[] {"민우", "001233"},
          U2, new String[] {"영표", "000412"},
          U3, new String[] {"의현", "007781"},
          U4, new String[] {"방문자", "009000"});

  @Autowired ApplicationContext context;
  @Autowired ApplicationEventPublisher eventPublisher;

  private final List<VcLockResult> locks = new CopyOnWriteArrayList<>();
  private ExecutorService side;

  @BeforeEach
  void recordLocks() {
    side = Executors.newCachedThreadPool();
    locks.clear();
    doAnswer(
            invocation -> {
              VcLockResult result = (VcLockResult) invocation.callRealMethod();
              locks.add(result);
              return result;
            })
        .when(repository)
        .viewerCountLock(anyString(), anyString(), any());
  }

  @AfterEach
  void stopSide() {
    side.shutdownNow();
  }

  private static void await(CountDownLatch latch) throws InterruptedException {
    assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
  }

  private List<ViewerCountPayload> viewerCounts() {
    return events.ofType(ViewerCountPublisher.EVENT_TYPE).stream()
        .map(Published::payload)
        .map(ViewerCountPayload.class::cast)
        .toList();
  }

  private static RoomMember member(UUID userId, boolean host) {
    String[] name = NAMES.get(userId);
    return new RoomMember(userId, name[0], name[1], host);
  }

  private void awaitPublisher() {
    assertThat(publisher.awaitIdle(Duration.ofSeconds(5))).isTrue();
  }

  /** 잠금 만료를 흉내 낸다 — 잠금 수명은 Redis 실시간이라 옮기는 시계로는 풀리지 않는다. */
  private void expireLock(String roomId) {
    redis.delete(roomKey(roomId, "viewer-count-lock"));
  }

  private void connectedUsers(String roomId, UUID... userIds) {
    for (UUID userId : userIds) {
      redis.opsForHash().put(roomKey(roomId, "users"), userId.toString(), "1");
    }
  }

  private void memberVersion(String roomId, long version, long hostVersion) {
    redis
        .opsForHash()
        .putAll(
            roomKey(roomId, "member-version"),
            Map.of("version", Long.toString(version), "hostVersion", Long.toString(hostVersion)));
  }

  /** 아무도 접속하지 않은 방의 빈 방 원소와, 그 마감을 이미 낸 목록 버전 — 방장 변경만 보는 시험이 곧 끝남 변화와 섞이지 않게 둔다. */
  private void closingAnnounced(String roomId, long closingAt) {
    redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(roomId), closingAt);
    redis
        .opsForHash()
        .put(roomKey(roomId, "member-version"), "closingAt", Long.toString(closingAt));
  }

  private void setHost(String roomId, UUID host, long hostVersion) {
    redis
        .opsForHash()
        .putAll(
            PresenceRedisKeys.roomInfo(roomId),
            Map.of("hostId", host.toString(), "hostVersion", Long.toString(hostVersion)));
  }

  private PresenceProperties properties() {
    return context.getBean(PresenceProperties.class);
  }

  @Nested
  @DisplayName("비회원")
  class Guest {

    private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-0000000000aa");

    @Autowired GuestDirectory guestDirectory;

    @Test
    @DisplayName("들어온 비회원은 시청자 diff에 비회원 명부의 이름·식별 코드로 실린다")
    void carriesGuestName() {
      guestDirectory.remember(
          new com.yris.cowatch.common.profile.DisplayName(GUEST, "졸린고양이", "004213"));
      repository.memberInit(R1, 0);

      subscribe("cg", GUEST, R1);
      awaitPublisher();

      assertThat(viewerCounts())
          .containsExactly(
              new ViewerCountPayload(
                  1,
                  1,
                  U1,
                  0,
                  List.of(new RoomMember(GUEST, "졸린고양이", "004213", false)),
                  List.of(),
                  null));
    }
  }

  @Nested
  @DisplayName("2초 잠금")
  class Batching {

    @Test
    @DisplayName("잠금 2초 안의 둘째 변화는 바로 나가지 않고 잠금이 풀린 뒤 스윕이 모아 내며, 그 뒤 바뀐 것이 없으면 원소만 지운다")
    void batchesWithinLock() {
      repository.memberInit(R1, 0);

      subscribe("c2", U2, R1);
      awaitPublisher();
      assertThat(viewerCounts())
          .containsExactly(
              new ViewerCountPayload(1, 1, U1, 0, List.of(member(U2, false)), List.of(), null));

      clock.setMillis(T + 500);
      subscribe("c3", U3, R1);
      awaitPublisher();
      assertThat(viewerCounts()).hasSize(1);
      assertThat(locks).containsExactly(VcLockResult.ACQUIRED, VcLockResult.BUSY);
      // 잠금 수명은 실제 시간이라, 미룬 원소는 옮기는 시계 T+500에 그때 남은 수명을 더한 자리다 — 지금 남은 수명보다 뒤면 된다.
      long remaining = redis.getExpire(roomKey(R1, "viewer-count-lock"), TimeUnit.MILLISECONDS);
      assertThat(timer(TimerKind.VC, R1)).isGreaterThanOrEqualTo((double) (T + 500 + remaining));

      expireLock(R1);
      clock.setMillis(T + 3000);
      sweeper.sweepOnce();
      assertThat(viewerCounts())
          .containsExactly(
              new ViewerCountPayload(1, 1, U1, 0, List.of(member(U2, false)), List.of(), null),
              new ViewerCountPayload(2, 2, U1, 0, List.of(member(U3, false)), List.of(), null));

      expireLock(R1);
      clock.setMillis(T + 6000);
      sweeper.sweepOnce();
      assertThat(viewerCounts()).hasSize(2);
      assertThat(timer(TimerKind.VC, R1)).isNull();
    }

    @Test
    @DisplayName("잠금 2초 안에 들어왔다 나간 사람은 발행되지 않고, 스윕은 바뀐 것이 없어 원소만 지우며 발행 집합은 그대로다")
    void cancelsOutWithinLock() {
      repository.memberInit(R1, 0);
      subscribe("c2", U2, R1);
      awaitPublisher();

      clock.setMillis(T + 300);
      subscribe("c4", U4, R1);
      clock.setMillis(T + 800);
      release("c4", U4, R1);
      awaitPublisher();
      expireLock(R1);
      clock.setMillis(T + 3000);
      sweeper.sweepOnce();

      assertThat(viewerCounts()).hasSize(1);
      assertThat(timer(TimerKind.VC, R1)).isNull();
      assertThat(redis.opsForSet().members(roomKey(R1, "published")))
          .containsExactly(U2.toString());
    }

    @Test
    @DisplayName("다른 서버가 잠금을 쥐고 있으면 BUSY이고 확인 발행 원소를 잠금의 남은 수명 뒤로 미룬다")
    void defersToLockExpiry() {
      // 잠금 수명은 실제 시간이다 — 느린 러너에서도 발행 전에 풀리지 않게 길게 쥔다.
      redis
          .opsForValue()
          .set(roomKey(R1, "viewer-count-lock"), "cw-000000000009", Duration.ofSeconds(30));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.VC.member(R1), T + 500);

      publisher.request(R1);
      awaitPublisher();

      long remaining = redis.getExpire(roomKey(R1, "viewer-count-lock"), TimeUnit.MILLISECONDS);
      assertThat(locks).containsExactly(VcLockResult.BUSY);
      assertThat(timer(TimerKind.VC, R1))
          .isBetween((double) (T + remaining), (double) (T + 30_000));
    }

    @Test
    @DisplayName("원소가 이미 잠금의 남은 수명보다 뒤면 BUSY여도 그대로 둔다")
    void keepsLaterTimerWhenBusy() {
      redis
          .opsForValue()
          .set(roomKey(R1, "viewer-count-lock"), "cw-000000000009", Duration.ofSeconds(30));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.VC.member(R1), T + 60_000);

      publisher.request(R1);
      awaitPublisher();

      assertThat(locks).containsExactly(VcLockResult.BUSY);
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 60_000));
    }
  }

  @Nested
  @DisplayName("방장 변경")
  class HostChange {

    @Test
    @DisplayName("접속 변화 없이 방장만 바뀌면 사건이 확인 발행을 1초 뒤로 예약하고, 그 발행은 목록 버전을 올려 새 방장과 버전만 싣는다")
    void publishesHostChangeOnly() {
      memberVersion(R1, 5, 0);
      closingAnnounced(R1, T + 60_000);
      setHost(R1, U2, 1);
      long s = T + 10_000;
      clock.setMillis(s);

      eventPublisher.publishEvent(new HostChanged(R1, U2, 1, "GRACE_EXPIRED", clock.instant()));

      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (s + 1000));
      clock.setMillis(s + 1000);
      sweeper.sweepOnce();
      assertThat(viewerCounts())
          .containsExactly(
              new ViewerCountPayload(
                  0,
                  6,
                  U2,
                  1,
                  List.of(),
                  List.of(),
                  EventEnvelope.at(Instant.ofEpochMilli(T + 60_000))));
    }

    @Test
    @DisplayName("이미 반영한 방장 버전으로 사건이 다시 오면 확인 발행은 바뀐 것이 없어 나가지 않는다")
    void skipsSameHostVersion() {
      memberVersion(R1, 6, 1);
      closingAnnounced(R1, T + 60_000);
      setHost(R1, U2, 1);

      eventPublisher.publishEvent(new HostChanged(R1, U2, 1, "GRACE_EXPIRED", clock.instant()));
      clock.setMillis(T + 1000);
      sweeper.sweepOnce();

      assertThat(viewerCounts()).isEmpty();
      assertThat(timer(TimerKind.VC, R1)).isNull();
    }
  }

  @Nested
  @DisplayName("목록 버전")
  class Versions {

    @Test
    @DisplayName("목록 버전·발행 집합이 없으면(저장소 비움) 버전을 지금 시각으로 시작하고 접속한 사람 모두를 들어온 사람으로 싣는다")
    void startsFromClockWhenEmpty() {
      assertThat(redis.hasKey(roomKey(R1, "member-version"))).isFalse();
      connectedUsers(R1, U1, U2);

      publisher.request(R1);
      awaitPublisher();

      ViewerCountPayload payload = viewerCounts().getFirst();
      assertThat(payload.memberVersion()).isEqualTo(T);
      assertThat(payload.joined()).containsExactlyInAnyOrder(member(U1, true), member(U2, false));
      assertThat(payload.left()).isEmpty();
    }

    @Test
    @DisplayName("목록 버전 키에 방장 알림 버전만 있어도 버전을 지금 시각으로 시작한다")
    void startsFromClockWithAnnouncedOnly() {
      redis.opsForHash().put(roomKey(R1, "member-version"), "announcedHostVersion", "0");
      connectedUsers(R1, U1, U2);

      publisher.request(R1);
      awaitPublisher();

      ViewerCountPayload payload = viewerCounts().getFirst();
      assertThat(payload.memberVersion()).isEqualTo(T);
      assertThat(payload.joined()).extracting(RoomMember::userId).containsExactlyInAnyOrder(U1, U2);
      assertThat(payload.left()).isEmpty();
    }

    @Test
    @DisplayName("변화분이 버전 7을 만든 뒤 닉네임 해소 중 버전이 8로 바뀌면 7은 보내지 않고 stale-version으로 센다")
    void dropsStaleVersion() throws Exception {
      memberVersion(R1, 6, 0);
      redis.opsForSet().add(roomKey(R1, "published"), U2.toString());
      connectedUsers(R1, U2, U3);
      CountDownLatch resolving = new CountDownLatch(1);
      CountDownLatch bumped = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                resolving.countDown();
                bumped.await(5, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .when(names)
          .resolve(any());
      double before = counter("yris.presence.viewer-count.dropped", "reason", "stale-version");

      publisher.request(R1);
      await(resolving);
      assertThat(hash(roomKey(R1, "member-version"))).containsEntry("version", "7");
      redis.opsForHash().put(roomKey(R1, "member-version"), "version", "8");
      bumped.countDown();
      awaitPublisher();

      assertThat(viewerCounts()).isEmpty();
      assertThat(counter("yris.presence.viewer-count.dropped", "reason", "stale-version"))
          .isEqualTo(before + 1);
    }
  }

  @Nested
  @DisplayName("로비·끝난 방·실패")
  class Targets {

    @Test
    @DisplayName("시청자 3으로 발행하면 로비 시청자 수를 한 번 고쳐 전체 시청자 점수가 3 × 10⁷ + 로비 순번 42가 된다")
    void updatesLobby() {
      redis.opsForHash().put(PresenceRedisKeys.roomInfo(R1), "lobbySeq", "42");
      connectedUsers(R1, U1, U2, U3);

      publisher.request(R1);
      awaitPublisher();

      verify(lobby, times(1)).update(R1, 3);
      assertThat(redis.opsForZSet().score(VIEWERS_ALL, R1)).isEqualTo(30_000_042d);
    }

    @Test
    @DisplayName("방 상태가 없는 방의 확인 발행 원소는 발행·로비 갱신 없이 지우고 absent로 센다")
    void dropsEndedRoom() {
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.VC.member(R1), T);
      redis.delete(PresenceRedisKeys.roomInfo(R1));
      double before = counter("yris.presence.viewer-count.dropped", "reason", "absent");

      sweeper.sweepOnce();

      assertThat(viewerCounts()).isEmpty();
      verify(lobby, never()).update(anyString(), anyLong());
      assertThat(timer(TimerKind.VC, R1)).isNull();
      assertThat(counter("yris.presence.viewer-count.dropped", "reason", "absent"))
          .isEqualTo(before + 1);
    }

    @Test
    @DisplayName("방 이벤트 발행이 실패해도 로비 갱신은 한 번 하고 지표만 남기며 목록 버전은 올라간 채다")
    void keepsLobbyUpdateWhenBusFails() {
      repository.memberInit(R1, 0);
      connectedUsers(R1, U2);
      events.failing = true;
      double before = counter("yris.presence.viewer-count.failed", "target", "bus");

      publisher.processDue(R1, "0");

      verify(lobby, times(1)).update(R1, 1);
      assertThat(counter("yris.presence.viewer-count.failed", "target", "bus"))
          .isEqualTo(before + 1);
      assertThat(hash(roomKey(R1, "member-version"))).containsEntry("version", "1");
    }
  }

  @Nested
  @DisplayName("발행 서버 사망")
  class DeadPublisher {

    @Test
    @DisplayName("구독 스크립트 뒤 실행기 전에 멈춘 서버의 변화는 1초 예약을 다른 서버 스윕이 이어 발행하고, 늦게 깨어난 요청은 다시 내지 않는다")
    void otherServerPublishesAfterRequesterStalls() throws Exception {
      repository.memberInit(R1, 0);
      CountDownLatch requested = new CountDownLatch(1);
      CountDownLatch resumed = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                requested.countDown();
                resumed.await(5, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .when(publisher)
          .request(R1);
      Future<?> hook = side.submit(() -> subscribe("c2", U2, R1));
      await(requested);

      clock.setMillis(T + 1000);
      try (PresenceBundle other = PresenceBundle.create(context, properties(), repository)) {
        other.sweeper.sweepOnce();

        assertThat(redis.opsForValue().get(roomKey(R1, "viewer-count-lock")))
            .isEqualTo(other.instanceId());
      }
      assertThat(viewerCounts())
          .containsExactly(
              new ViewerCountPayload(1, 1, U1, 0, List.of(member(U2, false)), List.of(), null));
      resumed.countDown();
      hook.get(5, TimeUnit.SECONDS);
      awaitPublisher();
      assertThat(viewerCounts()).hasSize(1);
    }

    @Test
    @DisplayName(
        "잠금만 잡고 변화분 전에 멈춘 서버가 있으면 다른 서버는 BUSY로 원소를 잠금 만료 뒤로 미루고, 풀린 뒤 그 시각에 발행하며 멈췄던 서버는 다시 내지 않는다")
    void otherServerPublishesAfterLockHolderStalls() throws Exception {
      repository.memberInit(R1, 0);
      CountDownLatch locked = new CountDownLatch(1);
      CountDownLatch resumed = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                locked.countDown();
                resumed.await(5, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .when(repository)
          .memberDiff(eq(R1), any());
      subscribe("c2", U2, R1);
      await(locked);
      assertThat(locks).containsExactly(VcLockResult.ACQUIRED);

      clock.setMillis(T + 1000);
      PresenceRedisRepository otherRepository = new PresenceRedisRepository(redis, properties());
      try (PresenceBundle other = PresenceBundle.create(context, properties(), otherRepository)) {
        other.sweeper.sweepOnce();
        assertThat(viewerCounts()).isEmpty();
        Double deferred = timer(TimerKind.VC, R1);
        assertThat(deferred).isGreaterThan((double) (T + 2000));

        expireLock(R1);
        clock.setMillis(deferred.longValue());
        other.sweeper.sweepOnce();
      }
      assertThat(viewerCounts())
          .containsExactly(
              new ViewerCountPayload(1, 1, U1, 0, List.of(member(U2, false)), List.of(), null));
      resumed.countDown();
      awaitPublisher();
      assertThat(viewerCounts()).hasSize(1);
    }
  }

  @Nested
  @DisplayName("발행 실행기")
  class Executor {

    /** R2 요청이 잠금 스크립트 앞에서 멈추는 저장소 — 단일 발행 스레드를 붙잡는다. */
    private PresenceRedisRepository blockingOnR2(CountDownLatch entered, CountDownLatch resume) {
      PresenceRedisRepository spied =
          spy(new PresenceRedisRepository(redis, context.getBean(PresenceProperties.class)));
      doAnswer(
              invocation -> {
                entered.countDown();
                resume.await(5, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .when(spied)
          .viewerCountLock(eq(R2), anyString(), any());
      return spied;
    }

    @Test
    @DisplayName("발행 대기열이 가득 차 실행기가 거절하면 요청을 버리고 rejected로 세며, 구독 스크립트가 건 예약을 스윕이 발행한다")
    void dropsRejectedRequest() throws Exception {
      CountDownLatch entered = new CountDownLatch(1);
      CountDownLatch resume = new CountDownLatch(1);
      PresenceProperties properties = PresenceBundle.withPublish(properties(), 1, 1);
      repository.memberInit(R1, 0);
      try (PresenceBundle server =
          PresenceBundle.create(context, properties, blockingOnR2(entered, resume))) {
        try {
          server.publisher.request(R2);
          assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
          server.publisher.request(R3);
          double before = counter("yris.presence.viewer-count.dropped", "reason", "rejected");

          LocalTables.subscribe(server.registry, "c2", U2, R1);
          server.service.onRoomSubscribed("c2", U2, R1);

          assertThat(counter("yris.presence.viewer-count.dropped", "reason", "rejected"))
              .isEqualTo(before + 1);
          assertThat(viewerCounts()).isEmpty();
          clock.setMillis(T + 1000);
          server.sweeper.sweepOnce();
          assertThat(viewerCounts())
              .containsExactly(
                  new ViewerCountPayload(1, 1, U1, 0, List.of(member(U2, false)), List.of(), null));
        } finally {
          resume.countDown();
        }
      }
    }

    @Test
    @DisplayName("실행기가 멈춘 동안 같은 방 요청 열 개는 하나로 합쳐져 재개 뒤 한 번만 처리된다")
    void coalescesSameRoomRequests() throws Exception {
      CountDownLatch entered = new CountDownLatch(1);
      CountDownLatch resume = new CountDownLatch(1);
      PresenceRedisRepository spied = blockingOnR2(entered, resume);
      PresenceProperties properties = PresenceBundle.withPublish(properties(), 1, 1000);
      try (PresenceBundle server = PresenceBundle.create(context, properties, spied)) {
        server.publisher.request(R2);
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

        for (int i = 0; i < 10; i++) {
          server.publisher.request(R1);
        }
        resume.countDown();

        assertThat(server.publisher.awaitIdle(Duration.ofSeconds(5))).isTrue();
        verify(spied, times(1)).viewerCountLock(eq(R1), anyString(), any());
      } finally {
        resume.countDown();
      }
    }
  }

  @Nested
  @DisplayName("본문")
  class Payload {

    @Test
    @DisplayName("강퇴 회수로 쌍이 풀리면 그 사람은 나간 사람으로 발행된다")
    void publishesKickedAsLeft() {
      repository.memberInit(R1, 0);
      doNothing().when(publisher).request(anyString());
      subscribe("c1", U1, R1);
      subscribe("c4", U4, R1);
      publisher.processDue(R1, "0");
      expireLock(R1);

      release("c4", U4, R1);
      publisher.processDue(R1, "0");

      assertThat(viewerCounts().getLast())
          .isEqualTo(new ViewerCountPayload(1, 2, U1, 0, List.of(), List.of(U4), null));
    }

    @Test
    @DisplayName("닉네임을 못 푼 들어온 사람은 두 닉네임 칸이 null이고 방장이 아니면 isHost가 false다")
    void keepsUnresolvedMember() {
      repository.memberInit(R1, 0);
      connectedUsers(R1, U3);
      doAnswer(
              invocation -> {
                @SuppressWarnings("unchecked")
                Map<UUID, com.yris.cowatch.common.profile.DisplayName> resolved =
                    new HashMap<>(
                        (Map<UUID, com.yris.cowatch.common.profile.DisplayName>)
                            invocation.callRealMethod());
                resolved.remove(U3);
                return resolved;
              })
          .when(names)
          .resolve(any());

      publisher.processDue(R1, "0");

      assertThat(viewerCounts().getFirst().joined())
          .containsExactly(new RoomMember(U3, null, null, false));
    }
  }

  @Nested
  @DisplayName("새 방 버전")
  class NewRoom {

    private RoomSnapshot room(String roomId) {
      return new RoomSnapshot(
          roomId,
          "새 방",
          RoomStatus.LIVE,
          null,
          null,
          null,
          null,
          0,
          0,
          null,
          clock.instant(),
          null,
          null,
          null,
          List.of(),
          null,
          null);
    }

    @Test
    @DisplayName("새 방 사건은 목록 버전 0과 방장 버전 0을 적고 방 색인에 넣는다")
    void initializesNewRoom() {
      openRoom(R5, U1, 0);

      eventPublisher.publishEvent(new RoomCreated(room(R5), clock.instant(), false));

      assertThat(hash(roomKey(R5, "member-version")))
          .containsExactlyInAnyOrderEntriesOf(Map.of("version", "0", "hostVersion", "0"));
      assertThat(redis.opsForSet().members(PresenceRedisKeys.ROOMS)).contains(R5);
    }

    @Test
    @DisplayName("목록 버전이 이미 있으면 새 방 사건이 덮지 않는다")
    void keepsExistingVersion() {
      openRoom(R5, U1, 0);
      redis.opsForHash().put(roomKey(R5, "member-version"), "version", "3");

      eventPublisher.publishEvent(new RoomCreated(room(R5), clock.instant(), false));

      assertThat(hash(roomKey(R5, "member-version"))).containsEntry("version", "3");
    }
  }
}
