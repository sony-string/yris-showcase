package com.yris.cowatch.presence.service;

import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.realtime.LocalTables;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.presence.MutableClock;
import com.yris.cowatch.presence.PresenceProbes;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.service.LobbyViewerCount;
import com.yris.cowatch.room.service.StubRoomFixtures;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 접속 상태 통합 테스트 공통 — {@code stub} 프로파일 + Testcontainers, 옮기는 시계(기준 T), 방 이벤트 캡처, 줄 세운 두 처리기, 스케줄 끔.
 *
 * <p>훅은 WebSocket 없이 직접 부르고, 「로컬 표에 있는 쌍」은 {@link LocalTables}로 만든다. 저장소·발행기·로비 시청자 수·닉네임 해소기는 스파이라
 * 호출을 세거나 실패를 끼울 수 있다(테스트마다 되돌려진다). 테스트마다 RDS·Redis를 비우고 고정 방을 다시 넣은 뒤 R1(방장 U1, 버전 0)을 Redis에
 * 되살린다.
 */
// 로컬 세션 감사(기본 10초)가 테스트 도중 LocalTables로 넣은 쌍을 거두지 않게 끈다.
@SpringBootTest(properties = "yris.realtime.audit.period=1h")
@ActiveProfiles("stub")
@Import({TestcontainersConfiguration.class, PresenceProbes.class})
public abstract class PresenceIntegrationTestSupport {

  protected static final long T = PresenceProbes.T;
  protected static final String R1 = "r_00000000000070008000000000000101";
  protected static final String R2 = "r_00000000000070008000000000000102";
  protected static final String R3 = "r_00000000000070008000000000000103";
  protected static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");
  protected static final UUID U2 = UUID.fromString("00000000-0000-7000-8000-000000000002");
  protected static final UUID U3 = UUID.fromString("00000000-0000-7000-8000-000000000003");
  protected static final UUID U4 = UUID.fromString("00000000-0000-7000-8000-000000000004");

  @Autowired protected MutableClock clock;
  @Autowired protected StringRedisTemplate redis;
  @Autowired protected DatabaseCleaner databaseCleaner;
  @Autowired protected StubRoomFixtures fixtures;
  @Autowired protected JdbcClient jdbcClient;
  @Autowired protected LocalSessionRegistry registry;
  @Autowired protected MeterRegistry meters;
  @Autowired protected PresenceService presence;
  @Autowired protected TimerSweeper sweeper;
  @Autowired protected InstanceHeartbeat heartbeat;
  @Autowired protected PresenceRebuilder rebuilder;
  @Autowired protected PresenceProbes.CapturingRoomEventBus events;
  @Autowired protected PresenceProbes.ScriptedDelegationHandler delegation;
  @Autowired protected PresenceProbes.ScriptedEmptyRoomHandler emptyRooms;

  @MockitoSpyBean protected PresenceRedisRepository repository;
  @MockitoSpyBean protected ViewerCountPublisher publisher;
  @MockitoSpyBean protected LobbyViewerCount lobby;
  @MockitoSpyBean protected RoomAccess roomAccess;
  @MockitoSpyBean protected RoomRedisRepository roomRedis;
  @MockitoSpyBean protected DisplayNameResolver names;

  @BeforeEach
  void resetPresence() {
    publisher.awaitIdle(Duration.ofSeconds(5));
    clock.setMillis(T);
    drainRetries();
    LocalTables.clear(registry);
    databaseCleaner.clear();
    flushRedis();
    fixtures.reset();
    roomAccess.find(R1);
    events.reset();
    delegation.reset();
    emptyRooms.reset();
  }

  /**
   * 고정 비번방 R2를 RDS에서 끝난 방으로 둔다(사건·Redis 쓰기 없음) — R2의 방장 U2가 R1의 위임에서 입장 순서 그대로 후보가 되게. 다른 열린 방의 방장은
   * 다른 후보 뒤로 밀린다.
   */
  protected void endFixtureR2() {
    jdbcClient
        .sql(
            """
            UPDATE room SET status = 'ENDED', end_reason = 'RESET', ended_at = now(), updated_at = now()
             WHERE room_uid = :uid AND status = 'LIVE'
            """)
        .param("uid", com.yris.cowatch.common.stub.StubFixtures.R2_UID)
        .update();
  }

  @AfterEach
  void clearLocalTable() {
    LocalTables.clear(registry);
  }

  /** 앞 테스트가 남긴 재시도 목록을 비운다 — 목록은 컨텍스트와 함께 남는다. */
  private void drainRetries() {
    for (int i = 0; i < 100 && presence.retryPending() > 0; i++) {
      presence.processRetries();
    }
  }

  protected void flushRedis() {
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
  }

  /** 방 도메인 스크립트 없이 열린 방 상태를 적는다 — 방장·방장 버전만. */
  protected void openRoom(String roomId, UUID host, long hostVersion) {
    redis
        .opsForHash()
        .putAll(
            PresenceRedisKeys.roomInfo(roomId),
            Map.of(
                "status",
                "LIVE",
                "hostId",
                host.toString(),
                "hostVersion",
                Long.toString(hostVersion),
                "lobbySeq",
                "1"));
  }

  /** 로컬 표에 쌍을 두고 구독 훅을 부른다(연결이 SUBSCRIBE를 처리하는 순서). */
  protected void subscribe(String connectionId, UUID userId, String roomId) {
    LocalTables.subscribe(registry, connectionId, userId, roomId);
    presence.onRoomSubscribed(connectionId, userId, roomId);
  }

  /** 로컬 표에서 쌍을 빼고 해제 훅을 부른다. */
  protected void release(String connectionId, UUID userId, String roomId) {
    LocalTables.release(registry, connectionId, roomId);
    presence.onRoomReleased(connectionId, userId, roomId);
  }

  protected Map<Object, Object> hash(String key) {
    return redis.opsForHash().entries(key);
  }

  protected String roomKey(String roomId, String kind) {
    return "cowatch:presence:room:" + roomId + ":" + kind;
  }

  protected Double timer(TimerKind kind, String roomId) {
    return redis.opsForZSet().score(PresenceRedisKeys.TIMERS, kind.member(roomId));
  }

  protected Instant at(long offsetMillis) {
    return Instant.ofEpochMilli(T + offsetMillis);
  }

  /** 태그가 맞는 카운터 전부의 합 — 적지 않은 태그(방 종료의 {@code bot_room} 등)로 나뉜 계열도 함께 센다. */
  protected double counter(String name, String... tags) {
    return meters.find(name).tags(tags).counters().stream().mapToDouble(Counter::count).sum();
  }

  /** 재구축 스레드가 빌 때까지 기다린다. */
  protected static void awaitRebuild(PresenceRebuilder target) {
    Awaitility.await().atMost(Duration.ofSeconds(10)).until(target::idle);
  }

  protected double gauge(String name) {
    return meters.get(name).gauge().value();
  }
}
