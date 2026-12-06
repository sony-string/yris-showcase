package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.realtime.LocalTables;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.config.RoomCloseProperties;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.room.service.RoomQueryService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 빈 방·회차 완료 종료 통합 테스트 공통 — 접속 상태 테스트 공통 위에 실제 빈 방 처리기를 스윕에 잇고, 쓰기 포트·제어 발행을 스파이로 둔다.
 *
 * <p>스윕은 대역 처리기를 부르지만 대역이 줄 세운 결과가 없으면 실제 빈 방 처리기로 넘긴다. 확인 발행은 멈춰 둔다(시청자 수 발행이 로그·지표를 흐리지 않게).
 * 테스트마다 종료 실행기가 빌 때까지 기다린다.
 */
@Import(RoomCloseIntegrationTestSupport.EndedRecorder.class)
public abstract class RoomCloseIntegrationTestSupport extends PresenceIntegrationTestSupport {

  protected static final long PERIOD = 60_000;

  @Autowired protected ApplicationContext context;
  @Autowired protected ApplicationEventPublisher eventPublisher;
  @Autowired protected JdbcClient jdbc;
  @Autowired protected EmptyRoomCloser closer;
  @Autowired protected RoomCloseExecutor roomClose;
  @Autowired protected RoomCloseProperties roomCloseProperties;

  @Autowired protected EndedRecorder ended;

  @MockitoSpyBean protected RoomLifecycle lifecycle;
  @MockitoSpyBean protected ControlPublisher control;
  @MockitoSpyBean protected RoomQueryService roomQueries;
  @MockitoSpyBean protected CatalogClient catalog;
  @MockitoSpyBean protected RoomRowRepository rows;

  protected ExecutorService side;

  @BeforeEach
  void useRealCloser() {
    assertThat(roomClose.awaitIdle(Duration.ofSeconds(5))).isTrue();
    doNothing().when(publisher).request(anyString());
    repository.memberInit(R1, 0);
    emptyRooms.delegate = closer;
    ended.events.clear();
    // 이 서버를 생존 집합에 둔다 — 스케줄을 끈 테스트에선 생존 갱신이 돌지 않아, 두지 않으면 대조가 이 서버의 쌍을 주인 없는 쌍으로 지운다.
    redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, registry.instanceId(), T);
    side = Executors.newCachedThreadPool();
  }

  @AfterEach
  void stopSide() {
    side.shutdownNow();
    roomClose.awaitIdle(Duration.ofSeconds(5));
  }

  protected PresenceProperties properties() {
    return context.getBean(PresenceProperties.class);
  }

  /** 끊김 훅 — 로컬 표에서 연결을 빼고 훅을 부른다. */
  protected void disconnect(String connectionId, UUID userId, String roomId) {
    LocalTables.disconnect(registry, connectionId);
    presence.onDisconnected(connectionId, userId, Set.of(roomId));
  }

  /** 그 방의 새 방 사건을 낸다 — 사건 시각은 {@code at}, 실행 시각은 지금 시계. */
  protected void roomCreated(String roomId, Instant at) {
    eventPublisher.publishEvent(new RoomCreated(roomAccess.find(roomId).orElseThrow(), at, false));
  }

  /** RDS의 상태·종료 사유 — 행이 없으면 빈 값. */
  protected Optional<String> rdsState(String roomId) {
    UUID uid = uidOf(roomId);
    return jdbc.sql("SELECT status, end_reason FROM room WHERE room_uid = :uid")
        .param("uid", uid)
        .query((rs, n) -> rs.getString("status") + "/" + rs.getString("end_reason"))
        .optional();
  }

  protected static UUID uidOf(String roomId) {
    String hex = roomId.substring(2);
    return UUID.fromString(hex.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
  }

  /** 그 방에 남은 접속 상태 키·색인 원소·타이머 원소. */
  protected List<String> presenceLeftovers(String roomId) {
    List<String> left = new ArrayList<>();
    for (String kind : List.of("users", "conns", "host-grace", "published", "member-version")) {
      if (Boolean.TRUE.equals(redis.hasKey(roomKey(roomId, kind)))) {
        left.add(kind);
      }
    }
    for (TimerKind kind : TimerKind.values()) {
      if (timer(kind, roomId) != null) {
        left.add("timer:" + kind);
      }
    }
    if (Boolean.TRUE.equals(redis.opsForSet().isMember(PresenceRedisKeys.ROOMS, roomId))) {
      left.add("index");
    }
    return left;
  }

  /**
   * 종료 실행기를 꽉 채운다 — 앞 테스트가 남긴 일이 없을 때까지 기다린 뒤 스레드를 모두 붙잡고(시작 확인) 대기열을 정확히 채운다. 그 뒤 넘기는 일은 반드시 거절된다.
   * 붙잡은 일은 {@code release}가 풀어 준다.
   */
  protected void fillRoomClose(CountDownLatch release) throws InterruptedException {
    assertThat(roomClose.awaitIdle(Duration.ofSeconds(10))).isTrue();
    RoomCloseProperties.Executor executor = roomCloseProperties.roomClose().executor();
    CountDownLatch running = new CountDownLatch(executor.poolSize());
    for (int i = 0; i < executor.poolSize(); i++) {
      roomClose.submit(
          "Blocker",
          "r_blocker",
          () -> {
            running.countDown();
            awaitQuietly(release);
          });
    }
    await(running);
    for (int i = 0; i < executor.queueCapacity(); i++) {
      roomClose.submit("Blocker", "r_blocker", () -> awaitQuietly(release));
    }
  }

  protected static void awaitQuietly(CountDownLatch release) {
    try {
      release.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  protected void awaitRoomClose() {
    assertThat(roomClose.awaitIdle(Duration.ofSeconds(10))).isTrue();
  }

  protected static void await(CountDownLatch latch) throws InterruptedException {
    assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
  }

  /** 방 종료 사건을 발행 스레드와 무관하게 모은다. */
  public static class EndedRecorder {

    public final List<RoomEnded> events = new CopyOnWriteArrayList<>();

    @EventListener
    void onEnded(RoomEnded event) {
      events.add(event);
    }
  }
}
