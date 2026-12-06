package com.yris.cowatch.presence.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.presence.PresenceTestProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;

/**
 * 접속 상태 스크립트 — 실제 Redis 컨테이너 위에서 스크립트 하나씩 돌려 키에 남은 것을 본다. Spring 컨텍스트를 띄우지 않는다.
 *
 * <p>방 도메인의 방 상태 hash·입장 순서는 필요한 필드만 직접 적는다(방장 {@code hostId}·{@code hostVersion}).
 */
class PresenceRedisRepositoryTest {

  static final long T = 1_790_000_000_000L;
  static final Instant NOW = Instant.ofEpochMilli(T);
  static final String R1 = "r_00000000000070008000000000000101";
  static final String R2 = "r_00000000000070008000000000000102";
  static final String R3 = "r_00000000000070008000000000000103";
  static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");
  static final UUID U2 = UUID.fromString("00000000-0000-7000-8000-000000000002");
  static final UUID U3 = UUID.fromString("00000000-0000-7000-8000-000000000003");
  static final UUID U4 = UUID.fromString("00000000-0000-7000-8000-000000000004");
  static final UUID U5 = UUID.fromString("00000000-0000-7000-8000-000000000005");
  static final UUID U9 = UUID.fromString("00000000-0000-7000-8000-000000000009");
  static final String I1 = "cw-000000000001";

  private static LettuceConnectionFactory connectionFactory;
  static StringRedisTemplate redis;
  static PresenceRedisRepository repository;

  @BeforeAll
  static void connect() {
    connectionFactory =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(
                TestcontainersConfiguration.redisHost(), TestcontainersConfiguration.redisPort()));
    connectionFactory.afterPropertiesSet();
    connectionFactory.start();
    redis = new StringRedisTemplate(connectionFactory);
    repository = new PresenceRedisRepository(redis, PresenceTestProperties.defaults());
  }

  @AfterAll
  static void disconnect() {
    connectionFactory.destroy();
  }

  @BeforeEach
  void flush() {
    redis.getConnectionFactory().getConnection().serverCommands().flushAll();
  }

  /** 열린 방 — 방장과 방장 버전만 적는다. */
  static void openRoom(String roomId, UUID host, long hostVersion) {
    redis
        .opsForHash()
        .putAll(
            PresenceRedisKeys.roomInfo(roomId),
            Map.of("status", "LIVE", "hostId", host.toString(), "hostVersion", "" + hostVersion));
  }

  static Map<Object, Object> hash(String key) {
    return redis.opsForHash().entries(key);
  }

  static Double timer(TimerKind kind, String roomId) {
    return redis.opsForZSet().score(PresenceRedisKeys.TIMERS, kind.member(roomId));
  }

  static Instant at(long offsetMillis) {
    return Instant.ofEpochMilli(T + offsetMillis);
  }

  /** 키 전부의 값 — 「어느 키도 바뀌지 않음」을 본다. hash는 필드 → 값, set은 원소, zset은 원소 → 점수. */
  static Map<String, Object> dump() {
    Map<String, Object> all = new HashMap<>();
    for (String key : redis.keys("cowatch:*")) {
      all.put(
          key,
          switch (redis.type(key)) {
            case HASH -> hash(key);
            case SET -> redis.opsForSet().members(key);
            case ZSET -> zset(key);
            default -> redis.opsForValue().get(key);
          });
    }
    return all;
  }

  static Map<String, Double> zset(String key) {
    Map<String, Double> scores = new HashMap<>();
    for (TypedTuple<String> tuple : redis.opsForZSet().rangeWithScores(key, 0, -1)) {
      scores.put(tuple.getValue(), tuple.getScore());
    }
    return scores;
  }

  @Nested
  @DisplayName("연결 추가·제거")
  class AddRemove {

    @Test
    @DisplayName("같은 쌍을 다시 더하면 EXISTS이고 사용자 연결 수는 그대로다")
    void keepsExistingPair() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U2, I1, NOW);

      AddResult again = repository.add(R1, "c1", U2, I1, NOW);

      assertThat(again.outcome()).isEqualTo(AddResult.Outcome.EXISTS);
      assertThat(hash(PresenceRedisKeys.users(R1))).containsExactly(Map.entry(U2.toString(), "1"));
    }

    @Test
    @DisplayName("모르는 쌍을 빼면 ABSENT이고 사용자 연결 수는 그대로이며 0 이하 필드가 생기지 않는다")
    void ignoresUnknownPair() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U2, I1, NOW);

      RemoveResult result = repository.remove(R1, "c9", I1, NOW);

      assertThat(result.outcome()).isEqualTo(RemoveResult.Outcome.ABSENT);
      assertThat(hash(PresenceRedisKeys.users(R1))).containsExactly(Map.entry(U2.toString(), "1"));
    }

    @Test
    @DisplayName("방 상태가 없는 방에 더하면 ROOM_ABSENT이고 그 방의 접속 상태 키·원소·색인이 생기지 않는다")
    void skipsEndedRoom() {
      AddResult result = repository.add(R3, "c1", U2, I1, NOW);

      assertThat(result.outcome()).isEqualTo(AddResult.Outcome.ROOM_ABSENT);
      assertThat(redis.keys("cowatch:presence:room:" + R3 + ":*")).isEmpty();
      assertThat(redis.opsForZSet().range(PresenceRedisKeys.TIMERS, 0, -1)).isEmpty();
      assertThat(redis.opsForSet().members(PresenceRedisKeys.ROOMS)).isEmpty();
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceConns(I1))).isEmpty();
    }

    @Test
    @DisplayName("방 상태가 없는 방에서 빼면 쌍과 연결 수만 빠지고 원소는 걸리지 않는다")
    void removesFromEndedRoomWithoutTimers() {
      openRoom(R3, U1, 0);
      repository.add(R3, "c1", U2, I1, NOW);
      redis.delete(PresenceRedisKeys.roomInfo(R3));
      redis.delete(PresenceRedisKeys.TIMERS);

      RemoveResult result = repository.remove(R3, "c1", I1, NOW);

      assertThat(result.outcome()).isEqualTo(RemoveResult.Outcome.REMOVED);
      assertThat(hash(PresenceRedisKeys.conns(R3))).isEmpty();
      assertThat(hash(PresenceRedisKeys.users(R3))).isEmpty();
      assertThat(redis.opsForZSet().range(PresenceRedisKeys.TIMERS, 0, -1)).isEmpty();
    }

    @Test
    @DisplayName("스레드 넷이 사용자 셋·연결 다섯·방 둘로 더하기·빼기를 1,000번 섞어도 연결 수·색인 불변식이 지켜진다")
    void keepsInvariantsUnderRace() throws Exception {
      openRoom(R1, U1, 0);
      openRoom(R2, U1, 0);
      List<UUID> users = List.of(U1, U2, U3);
      List<String> rooms = List.of(R1, R2);
      CountDownLatch start = new CountDownLatch(1);
      List<Callable<Void>> workers = new ArrayList<>();
      for (int w = 0; w < 4; w++) {
        Random random = new Random(w);
        workers.add(
            () -> {
              start.await();
              for (int i = 0; i < 250; i++) {
                int conn = random.nextInt(5);
                String room = rooms.get(random.nextInt(2));
                if (random.nextBoolean()) {
                  repository.add(room, "c" + conn, users.get(conn % 3), I1, NOW);
                } else {
                  repository.remove(room, "c" + conn, I1, NOW);
                }
              }
              return null;
            });
      }

      try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
        List<Future<Void>> futures = new ArrayList<>();
        for (Callable<Void> worker : workers) {
          futures.add(pool.submit(worker));
        }
        start.countDown();
        for (Future<Void> future : futures) {
          future.get();
        }
      }

      List<String> expectedIndex = new ArrayList<>();
      for (String room : rooms) {
        Map<Object, Object> conns = hash(PresenceRedisKeys.conns(room));
        Map<Object, Object> counts = hash(PresenceRedisKeys.users(room));
        for (UUID user : users) {
          long expected =
              conns.values().stream().filter(v -> v.toString().startsWith(user + "|")).count();
          Object actual = counts.get(user.toString());
          assertThat(actual == null ? 0 : Long.parseLong(actual.toString()))
              .as("%s %s", room, user)
              .isEqualTo(expected);
        }
        assertThat(counts.values()).allMatch(v -> Long.parseLong(v.toString()) > 0);
        conns.keySet().forEach(conn -> expectedIndex.add(room + "|" + conn));
      }
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceConns(I1)))
          .containsExactlyInAnyOrderElementsOf(expectedIndex);
    }
  }

  @Nested
  @DisplayName("위임 완료")
  class HandoverComplete {

    @Test
    @DisplayName("유예 기록이 넘겨받은 (부재 방장, 버전)이고 지금 방장의 연결이 있으면 기록과 원소를 지우고 새 유예는 없다")
    void clearsGraceWhenNewHostConnected() {
      openRoom(R1, U2, 1);
      repository.add(R1, "c2", U2, I1, NOW);
      graceFor(R1, U1, 0);

      HandoverResult result = repository.handoverComplete(R1, U1, 0, NOW);

      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(result.graceStarted()).isFalse();
    }

    @Test
    @DisplayName("지금 방장의 연결이 없으면 옛 기록을 지운 뒤 새 방장의 유예를 곧바로 건다")
    void startsGraceForAbsentNewHost() {
      openRoom(R1, U2, 1);
      graceFor(R1, U1, 0);

      HandoverResult result = repository.handoverComplete(R1, U1, 0, NOW);

      assertThat(result.graceStarted()).isTrue();
      assertThat(hash(PresenceRedisKeys.hostGrace(R1)))
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1")
          .containsEntry("held", "0");
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + 60_000));
    }

    @Test
    @DisplayName("유예 기록이 이미 새 방장 것이면 그대로 두고 새 유예도 걸지 않는다")
    void keepsNewerGrace() {
      openRoom(R1, U2, 1);
      graceFor(R1, U2, 1);

      HandoverResult result = repository.handoverComplete(R1, U1, 0, NOW);

      assertThat(result.graceStarted()).isFalse();
      assertThat(hash(PresenceRedisKeys.hostGrace(R1)))
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + 1));
    }

    private void graceFor(String roomId, UUID absent, long version) {
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.hostGrace(roomId),
              Map.of("absentHost", absent.toString(), "hostVersion", "" + version, "held", "0"));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.GRACE.member(roomId), T + 1);
    }
  }

  @Nested
  @DisplayName("방을 만들 때 건 유예")
  class CreatedRoomGrace {

    @Test
    @DisplayName("새 방의 타이머 확인은 새로 거는 유예에 cause=created를 적고, 그냥 타이머 확인은 적지 않는다")
    void marksCauseOnlyForCreatedRoom() {
      openRoom(R1, U1, 0);
      openRoom(R2, U1, 0);

      assertThat(repository.ensureTimersForCreatedRoom(R1, NOW).graceStarted()).isTrue();
      assertThat(repository.ensureTimers(R2, NOW).graceStarted()).isTrue();

      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).containsEntry("cause", "created");
      assertThat(hash(PresenceRedisKeys.hostGrace(R2))).doesNotContainKey("cause");
    }

    @Test
    @DisplayName("방장의 첫 연결이 방을 만들 때 건 유예를 지우면 해소와 함께 그 원인을 알린다 — 그냥 유예면 원인 없이 해소만 알린다")
    void reportsCauseWhenHostResolvesGrace() {
      openRoom(R1, U1, 0);
      openRoom(R2, U1, 0);
      repository.ensureTimersForCreatedRoom(R1, NOW);
      repository.ensureTimers(R2, NOW);

      AddResult created = repository.add(R1, "c1", U1, I1, NOW);
      AddResult plain = repository.add(R2, "c2", U1, I1, NOW);

      assertThat(created.graceResolved()).isTrue();
      assertThat(created.createdRoomGrace()).isTrue();
      assertThat(plain.graceResolved()).isTrue();
      assertThat(plain.createdRoomGrace()).isFalse();
    }

    @Test
    @DisplayName("유예 판정은 방을 만들 때 건 유예인지를 PROCEED·HOST_BACK·EMPTY_FIRST·ROOM_ABSENT에 싣는다")
    void claimCarriesCause() {
      openRoom(R1, U1, 0);
      repository.ensureTimersForCreatedRoom(R1, NOW);
      repository.add(R1, "c2", U2, I1, NOW);

      GraceClaim proceed = repository.graceClaim(R1, at(60_000));
      assertThat(proceed.outcome()).isEqualTo(GraceClaim.Outcome.PROCEED);
      assertThat(proceed.createdRoomGrace()).isTrue();

      redis.opsForHash().put(PresenceRedisKeys.users(R1), U1.toString(), "1");
      GraceClaim back = repository.graceClaim(R1, at(60_000));
      assertThat(back.outcome()).isEqualTo(GraceClaim.Outcome.HOST_BACK);
      assertThat(back.createdRoomGrace()).isTrue();

      redis.delete(PresenceRedisKeys.users(R1));
      redis.delete(PresenceRedisKeys.conns(R1));
      repository.ensureTimersForCreatedRoom(R1, NOW);
      GraceClaim emptyFirst = repository.graceClaim(R1, at(60_000));
      assertThat(emptyFirst.outcome()).isEqualTo(GraceClaim.Outcome.EMPTY_FIRST);
      assertThat(emptyFirst.createdRoomGrace()).isTrue();

      redis.delete(PresenceRedisKeys.roomInfo(R1));
      GraceClaim ended = repository.graceClaim(R1, at(60_000));
      assertThat(ended.outcome()).isEqualTo(GraceClaim.Outcome.ROOM_ABSENT);
      assertThat(ended.createdRoomGrace()).isTrue();
    }
  }

  @Nested
  @DisplayName("복구 표시")
  class StaleMarks {

    private static final String DEAD = "cw-000000000008";

    /** 방장이 U1(버전 0)에서 U2(버전 1)로 바뀌었는데 U1의 유예가 남은 방. */
    private void staleGrace() {
      openRoom(R1, U2, 1);
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.hostGrace(R1),
              Map.of("absentHost", U1.toString(), "hostVersion", "0", "held", "0"));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.GRACE.member(R1), T + 30_000);
    }

    private Map<Object, Object> marks() {
      return hash(PresenceRedisKeys.hostStale(R1));
    }

    @Test
    @DisplayName("지금 방장의 새 연결이 낡은 유예를 지우면 유예 해소로 알리지 않고 (유예 버전 → 부재 방장) 표시와 지금 마감의 복구 원소를 남긴다")
    void marksWhenHostConnects() {
      staleGrace();
      repository.add(R1, "c1", U3, I1, NOW);

      AddResult result = repository.add(R1, "c2", U2, I1, NOW);

      assertThat(result.graceResolved()).isFalse();
      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).isEmpty();
      assertThat(marks()).containsExactly(Map.entry("0", U1.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) T);
    }

    @Test
    @DisplayName("지금 방장의 마지막 연결이 끊겨 낡은 유예를 새 유예로 덮으면 표시를 남긴다")
    void marksWhenHostLeaves() {
      openRoom(R1, U2, 1);
      repository.add(R1, "c2", U2, I1, NOW);
      staleGrace();

      repository.remove(R1, "c2", I1, NOW);

      assertThat(hash(PresenceRedisKeys.hostGrace(R1)))
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(marks()).containsExactly(Map.entry("0", U1.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) (T + 1000));
    }

    @Test
    @DisplayName("주인 없는 쌍 정리가 지금 방장의 마지막 연결을 지워 낡은 유예를 덮으면 표시를 남긴다")
    void marksWhenOrphanedHostRemoved() {
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, I1, T);
      openRoom(R1, U2, 1);
      repository.add(R1, "c2", U2, "cw-000000000009", NOW);
      staleGrace();

      repository.removeOrphanConns(R1, NOW);

      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).containsEntry("absentHost", U2.toString());
      assertThat(marks()).containsExactly(Map.entry("0", U1.toString()));
    }

    @Test
    @DisplayName("서버 정리가 지금 방장의 마지막 연결을 지워 낡은 유예를 덮으면 표시를 남긴다")
    void marksWhenDeadInstanceCleaned() {
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, DEAD, T);
      openRoom(R1, U2, 1);
      repository.add(R1, "c2", U2, DEAD, NOW);
      staleGrace();

      DeadInstanceResult result = repository.cleanOwnInstance(DEAD, NOW);

      assertThat(result.gracesStarted()).isEqualTo(1);

      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).containsEntry("absentHost", U2.toString());
      assertThat(marks()).containsExactly(Map.entry("0", U1.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) (T + 1000));
    }

    @Test
    @DisplayName("타이머 확인이 방장 버전보다 뒤처진 유예를 지우면 표시를 남긴다")
    void marksWhenEnsureClearsBehindGrace() {
      staleGrace();

      repository.ensureTimers(R1, NOW);

      assertThat(hash(PresenceRedisKeys.hostGrace(R1)))
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(marks()).containsExactly(Map.entry("0", U1.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) T);
    }

    @Test
    @DisplayName("유예 판정이 낡은 방장을 지우면 STALE_HOST와 함께 표시·복구 원소를 남긴다")
    void marksWhenGraceClaimFindsStaleHost() {
      staleGrace();

      GraceClaim claim = repository.graceClaim(R1, at(30_000));

      assertThat(claim.outcome()).isEqualTo(GraceClaim.Outcome.STALE_HOST);
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(marks()).containsExactly(Map.entry("0", U1.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) (T + 30_000));
    }

    @Test
    @DisplayName("버전이 같은데 부재 방장만 어긋난 유예는 위임이 반영된 게 아니라 표시를 남기지 않는다")
    void skipsSameVersionMismatch() {
      openRoom(R1, U1, 0);
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.hostGrace(R1),
              Map.of("absentHost", U9.toString(), "hostVersion", "0", "held", "0"));

      repository.ensureTimers(R1, NOW);

      assertThat(marks()).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    @Test
    @DisplayName("지금 방장의 유예를 지울 때는 표시를 남기지 않는다")
    void skipsCurrentGrace() {
      openRoom(R1, U2, 1);
      repository.ensureTimers(R1, NOW);

      repository.add(R1, "c2", U2, I1, NOW);

      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).isEmpty();
      assertThat(marks()).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    @Test
    @DisplayName("표시가 여러 칸 쌓이면 버전마다 남고, 복구 원소는 더 이른 마감으로만 당겨진다")
    void accumulatesMarksAndKeepsEarliestDue() {
      staleGrace();
      repository.ensureTimers(R1, at(40_000));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) (T + 40_000));

      openRoom(R1, U3, 2);
      repository.add(R1, "c3", U3, I1, at(10_000));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) (T + 10_000));

      openRoom(R1, U4, 3);
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.hostGrace(R1),
              Map.of("absentHost", U3.toString(), "hostVersion", "2", "held", "0"));
      repository.ensureTimers(R1, at(50_000));

      assertThat(marks())
          .containsOnly(
              Map.entry("0", U1.toString()),
              Map.entry("1", U2.toString()),
              Map.entry("2", U3.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) (T + 10_000));
    }

    @Test
    @DisplayName("위임 완료는 넘겨받은 (부재 방장, 버전)의 표시만 지우고, 남은 표시가 없으면 복구 원소도 지운다")
    void handoverCompleteClearsOwnMark() {
      openRoom(R1, U4, 3);
      redis
          .opsForHash()
          .putAll(PresenceRedisKeys.hostStale(R1), Map.of("1", U2.toString(), "2", U3.toString()));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T);

      repository.handoverComplete(R1, U9, 1, NOW);
      assertThat(marks()).hasSize(2);

      repository.handoverComplete(R1, U2, 1, NOW);
      assertThat(marks()).containsExactly(Map.entry("2", U3.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) T);

      repository.handoverComplete(R1, U3, 2, NOW);
      assertThat(marks()).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    @Test
    @DisplayName("앞선 버전의 표시가 기다리는데 리스너가 남기지 못해 유예가 그대로면, 위임 완료가 유예를 지우기 전에 표시로 적고 복구 원소를 지금으로 당긴다")
    void handoverCompleteMarksOwnGraceWhenEarlierWaits() {
      openRoom(R1, U3, 2);
      redis.opsForHash().put(PresenceRedisKeys.hostStale(R1), "0", U1.toString());
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T + 5000);
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.hostGrace(R1),
              Map.of("absentHost", U2.toString(), "hostVersion", "1", "held", "0"));

      repository.handoverComplete(R1, U2, 1, NOW);

      assertThat(marks())
          .containsOnly(Map.entry("0", U1.toString()), Map.entry("1", U2.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) T);
      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).containsEntry("absentHost", U3.toString());
    }

    @Test
    @DisplayName("앞선 표시가 없으면 위임 완료는 자기 유예를 표시로 남기지 않는다")
    void handoverCompleteLeavesNoMarkWithoutEarlier() {
      openRoom(R1, U2, 1);
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.hostGrace(R1),
              Map.of("absentHost", U1.toString(), "hostVersion", "0", "held", "0"));

      repository.handoverComplete(R1, U1, 0, NOW);

      assertThat(marks()).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    @Test
    @DisplayName("앞선 버전의 표시가 남아 있으면 위임 완료는 자기 표시를 지우지 않는다 — 앞 칸의 다음 방장 단서다")
    void handoverCompleteKeepsOwnMarkWhenEarlierWaits() {
      openRoom(R1, U3, 2);
      redis
          .opsForHash()
          .putAll(PresenceRedisKeys.hostStale(R1), Map.of("0", U1.toString(), "1", U2.toString()));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T);

      repository.handoverComplete(R1, U2, 1, NOW);

      assertThat(marks())
          .containsOnly(Map.entry("0", U1.toString()), Map.entry("1", U2.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) T);
    }

    @Test
    @DisplayName("복구 판정은 표시를 지우지 않고 읽은 점수·지금 방장·버전 오름차순 표시를 돌려준다")
    void claimReturnsMarksWithoutDeleting() {
      openRoom(R1, U3, 2);
      redis
          .opsForHash()
          .putAll(PresenceRedisKeys.hostStale(R1), Map.of("1", U2.toString(), "0", U1.toString()));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T);

      StaleClaim claim = repository.staleClaim(R1, NOW);

      assertThat(claim.outcome()).isEqualTo(StaleClaim.Outcome.PROCEED);
      assertThat(claim.score()).isEqualTo(Long.toString(T));
      assertThat(claim.currentHostId()).isEqualTo(U3);
      assertThat(claim.currentHostVersion()).isEqualTo(2);
      assertThat(claim.marks()).containsExactly(Map.entry(0L, U1), Map.entry(1L, U2));
      assertThat(marks()).hasSize(2);
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) T);
    }

    @Test
    @DisplayName("복구 판정 — 원소가 없으면 GONE, 마감 전이면 NOT_DUE, 표시가 없으면 원소만 지우고 STALE")
    void claimOutcomes() {
      openRoom(R1, U2, 1);
      assertThat(repository.staleClaim(R1, NOW).outcome()).isEqualTo(StaleClaim.Outcome.GONE);

      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T + 1);
      assertThat(repository.staleClaim(R1, NOW).outcome()).isEqualTo(StaleClaim.Outcome.NOT_DUE);

      assertThat(repository.staleClaim(R1, at(1)).outcome()).isEqualTo(StaleClaim.Outcome.STALE);
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    @Test
    @DisplayName("복구 판정에서 방 상태가 없으면 표시와 원소를 지우고 ROOM_ABSENT")
    void claimClearsEndedRoom() {
      redis.opsForHash().put(PresenceRedisKeys.hostStale(R1), "0", U1.toString());
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T);

      StaleClaim claim = repository.staleClaim(R1, NOW);

      assertThat(claim.outcome()).isEqualTo(StaleClaim.Outcome.ROOM_ABSENT);
      assertThat(marks()).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    @Test
    @DisplayName("복구 완료는 넘긴 표시 중 값이 그대로인 것만 지우고, 그 사이 새 표시가 쌓였으면 복구 원소를 그대로 남긴다")
    void doneKeepsNewMarks() {
      redis
          .opsForHash()
          .putAll(PresenceRedisKeys.hostStale(R1), Map.of("0", U1.toString(), "1", U2.toString()));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T);

      long left = repository.staleDone(R1, Map.of(0L, U1, 1L, U9), Set.of(), at(5000));

      assertThat(left).isEqualTo(1);
      assertThat(marks()).containsExactly(Map.entry("1", U2.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) T);

      assertThat(repository.staleDone(R1, Map.of(1L, U2), Set.of(), at(5000))).isZero();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    @Test
    @DisplayName("다음 방장을 풀지 못한 표시는 그 사이 한 칸 위 표시가 생겼으면 남고, 복구 원소도 그대로라 다음 스윕이 곧 푼다")
    void doneKeepsUnresolvedMarkWhenNextMarkArrived() {
      redis
          .opsForHash()
          .putAll(PresenceRedisKeys.hostStale(R1), Map.of("0", U1.toString(), "1", U2.toString()));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T);

      long left = repository.staleDone(R1, Map.of(0L, U1), Set.of(0L), at(5000));

      assertThat(left).isEqualTo(2);
      assertThat(marks()).containsKey("0");
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) T);
    }

    @Test
    @DisplayName("다음 방장을 풀지 못한 표시는 한 칸 위 버전의 유예가 남아 있으면 남고, 단서를 기다리는 표시만 남아 복구 원소를 다음 시도 시각으로 옮긴다")
    void doneKeepsUnresolvedMarkWhileNextGraceExists() {
      redis.opsForHash().put(PresenceRedisKeys.hostStale(R1), "0", U1.toString());
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.hostGrace(R1),
              Map.of("absentHost", U2.toString(), "hostVersion", "1", "held", "0"));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T);

      long left = repository.staleDone(R1, Map.of(0L, U1), Set.of(0L), at(5000));

      assertThat(left).isEqualTo(1);
      assertThat(marks()).containsExactly(Map.entry("0", U1.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) (T + 5000));
    }

    @Test
    @DisplayName("다음 방장을 풀지 못한 표시는 풀 단서(한 칸 위 표시·그 버전의 유예)가 없으면 지워 영원히 남지 않는다")
    void doneDropsUnresolvedMarkWithoutClue() {
      redis.opsForHash().put(PresenceRedisKeys.hostStale(R1), "0", U1.toString());
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.hostGrace(R1),
              Map.of("absentHost", U3.toString(), "hostVersion", "2", "held", "0"));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T);

      long left = repository.staleDone(R1, Map.of(0L, U1), Set.of(0L), at(5000));

      assertThat(left).isZero();
      assertThat(marks()).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }
  }

  @Nested
  @DisplayName("후보 읽기")
  class Candidates {

    @BeforeEach
    void room() {
      openRoom(R1, U1, 0);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U1.toString(), 100);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U2.toString(), 200);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U3.toString(), 200);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U4.toString(), 300);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U5.toString(), 400);
      for (UUID user : List.of(U2, U3, U4, U5)) {
        repository.add(R1, "c-" + user, user, I1, NOW);
      }
    }

    @Test
    @DisplayName("입장 순서대로 접속 중인 후보를 모두 담고, 해소 대상은 빼되 접속으로 알리며 부재 방장 연결 0을 준다")
    void picksInJoinOrder() {
      CandidateRead read = repository.candidates(R1, U1, U5);

      assertThat(read.candidates()).extracting(Candidate::userId).containsExactly(U2, U3, U4);
      assertThat(read.absentHostConnections()).isZero();
      assertThat(read.resolveToConnected()).isTrue();
      assertThat(read.roomAbsent()).isFalse();
    }

    @Test
    @DisplayName("점수가 같은 후보도 모두 담는다")
    void keepsAllTies() {
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U4.toString(), 200);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U5.toString(), 200);

      CandidateRead read = repository.candidates(R1, U1, null);

      assertThat(read.candidates())
          .extracting(Candidate::userId)
          .containsExactlyInAnyOrder(U2, U3, U4, U5);
    }

    @Test
    @DisplayName("입장 순서가 한 쪽(100명)을 넘어도 끝까지 읽어 접속 중인 사람만 모두 담는다 — 다른 방 방장 거르기가 뒤 후보를 놓치지 않게")
    void readsEveryPage() {
      List<UUID> connected = new ArrayList<>();
      for (int i = 0; i < 250; i++) {
        UUID user = UUID.fromString(String.format("00000000-0000-7000-8000-1%011d", i));
        redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), user.toString(), 1_000 + i);
        if (i % 10 != 0) {
          repository.add(R1, "c-" + user, user, I1, NOW);
          connected.add(user);
        }
      }

      CandidateRead read = repository.candidates(R1, U1, null);

      assertThat(read.candidates()).hasSize(4 + connected.size());
      assertThat(read.candidates().subList(4, read.candidates().size()))
          .extracting(Candidate::userId)
          .containsExactlyElementsOf(connected);
    }

    @Test
    @DisplayName("부재 방장이 접속해 있으면 그 연결 수를 준다")
    void countsAbsentHostConnections() {
      repository.add(R1, "c-host", U1, I1, NOW);

      assertThat(repository.candidates(R1, U1, U5).absentHostConnections()).isEqualTo(1);
    }

    @Test
    @DisplayName("강퇴돼 입장 순서에 없는 해소 대상은 접속 중이어도 접속으로 보지 않는다")
    void ignoresKickedResolveTarget() {
      redis.opsForZSet().remove(PresenceRedisKeys.joinOrder(R1), U5.toString());

      CandidateRead read = repository.candidates(R1, U1, U5);

      assertThat(read.resolveToConnected()).isFalse();
      assertThat(read.candidates()).extracting(Candidate::userId).containsExactly(U2, U3, U4);
    }

    @Test
    @DisplayName("방 상태가 없으면 ROOM_ABSENT이고 쓰지 않는다")
    void reportsAbsentRoom() {
      List<String> before = new ArrayList<>(redis.keys("cowatch:*"));

      CandidateRead read = repository.candidates(R3, U1, U5);

      assertThat(read.roomAbsent()).isTrue();
      assertThat(redis.keys("cowatch:*")).containsExactlyInAnyOrderElementsOf(before);
    }
  }

  @Nested
  @DisplayName("방장 알림 선점")
  class HostAnnounce {

    @Test
    @DisplayName("지금 버전 3에서 3·3·2 순서면 ANNOUNCE·DUPLICATE·STALE이다")
    void announcesOncePerVersion() {
      openRoom(R1, U1, 3);

      assertThat(repository.hostAnnounce(R1, 3)).isEqualTo(AnnounceResult.ANNOUNCE);
      assertThat(repository.hostAnnounce(R1, 3)).isEqualTo(AnnounceResult.DUPLICATE);
      assertThat(repository.hostAnnounce(R1, 2)).isEqualTo(AnnounceResult.STALE);
    }

    @Test
    @DisplayName("같은 새 버전을 두 서버가 동시에 알리려 하면 ANNOUNCE는 한 번뿐이다")
    void announcesOnceUnderRace() throws Exception {
      openRoom(R1, U1, 3);
      repository.hostAnnounce(R1, 3);
      openRoom(R1, U1, 4);
      CountDownLatch start = new CountDownLatch(1);
      Callable<AnnounceResult> announce =
          () -> {
            start.await();
            return repository.hostAnnounce(R1, 4);
          };

      List<AnnounceResult> results = new ArrayList<>();
      try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
        Future<AnnounceResult> first = pool.submit(announce);
        Future<AnnounceResult> second = pool.submit(announce);
        start.countDown();
        results.add(first.get());
        results.add(second.get());
      }

      assertThat(results)
          .containsExactlyInAnyOrder(AnnounceResult.ANNOUNCE, AnnounceResult.DUPLICATE);
    }

    @Test
    @DisplayName("저장된 값이 지금 방장 버전보다 크면(대체 초기화 뒤) 낡은 값으로 보고 덮어쓴다")
    void overwritesValueAheadOfRoom() {
      openRoom(R1, U1, 1);
      redis.opsForHash().put(PresenceRedisKeys.memberVersion(R1), "announcedHostVersion", "3");

      assertThat(repository.hostAnnounce(R1, 1)).isEqualTo(AnnounceResult.ANNOUNCE);
      assertThat(hash(PresenceRedisKeys.memberVersion(R1)))
          .containsExactly(Map.entry("announcedHostVersion", "1"));
    }

    @Test
    @DisplayName("방 상태가 없으면 ROOM_ABSENT이고 버전 키가 생기지 않는다")
    void reportsAbsentRoom() {
      assertThat(repository.hostAnnounce(R3, 1)).isEqualTo(AnnounceResult.ROOM_ABSENT);
      assertThat(redis.hasKey(PresenceRedisKeys.memberVersion(R3))).isFalse();
    }
  }

  @Nested
  @DisplayName("주인 없는 쌍 정리")
  class OrphanConns {

    @BeforeEach
    void pairs() {
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, I1, T);
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, "cw-000000000008", T - 40_000);
    }

    private void seed() {
      repository.add(R1, "c1", U1, I1, NOW);
      repository.add(R1, "c7", U2, "cw-000000000009", NOW);
      repository.add(R1, "c8", U3, "cw-000000000008", NOW);
      redis.delete(PresenceRedisKeys.TIMERS);
    }

    @Test
    @DisplayName("생존 점수가 없는 서버의 쌍만 지우고 오래된 점수의 서버는 두며, 마지막 연결이면 확인 발행을 예약한다")
    void removesOnlyPairsWithoutHeartbeat() {
      openRoom(R1, U1, 0);
      seed();

      OrphanResult result = repository.removeOrphanConns(R1, NOW);

      assertThat(result).isEqualTo(new OrphanResult(false, 1));
      assertThat(hash(PresenceRedisKeys.users(R1)))
          .containsOnly(Map.entry(U1.toString(), "1"), Map.entry(U3.toString(), "1"));
      assertThat(redis.hasKey(PresenceRedisKeys.instanceConns("cw-000000000009"))).isFalse();
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 1000));
      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).isEmpty();
    }

    @Test
    @DisplayName("지운 쌍이 지금 방장의 마지막 연결이면 유예를 건다")
    void startsGraceForOrphanedHost() {
      openRoom(R1, U2, 1);
      seed();

      OrphanResult result = repository.removeOrphanConns(R1, NOW);

      assertThat(result.graceStarted()).isTrue();
      assertThat(hash(PresenceRedisKeys.hostGrace(R1)))
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + 60_000));
    }

    @Test
    @DisplayName("방 상태가 없으면 ABSENT이고 쓰지 않는다")
    void reportsAbsentRoom() {
      List<String> before = new ArrayList<>(redis.keys("cowatch:*"));

      OrphanResult result = repository.removeOrphanConns(R3, NOW);

      assertThat(result.roomAbsent()).isTrue();
      assertThat(redis.keys("cowatch:*")).containsExactlyInAnyOrderElementsOf(before);
    }
  }

  @Nested
  @DisplayName("조건부 원소 연산")
  class ConditionalTimers {

    @Test
    @DisplayName("읽은 뒤 원소가 다른 점수로 다시 걸렸으면 지우기·옮기기 모두 0이고 새 원소가 남는다")
    void keepsReplacedTimer() {
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.GRACE.member(R1), T + 60_000);
      String readScore = Long.toString(T + 60_000);
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.GRACE.member(R1), T + 90_000);

      assertThat(repository.timerDone(TimerKind.GRACE, R1, readScore)).isFalse();
      assertThat(repository.timerPostpone(TimerKind.GRACE, R1, readScore, at(65_000))).isFalse();
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + 90_000));
    }

    @Test
    @DisplayName("점수가 읽었을 때 그대로면 옮기고, 그 점수로 다시 지우면 지운다")
    void movesAndRemovesUnchangedTimer() {
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(R1), T);

      assertThat(repository.timerPostpone(TimerKind.EMPTY, R1, Long.toString(T), at(5000)))
          .isTrue();
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 5000));
      assertThat(repository.timerDone(TimerKind.EMPTY, R1, Long.toString(T + 5000))).isTrue();
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    }
  }

  @Nested
  @DisplayName("타이머 확인")
  class EnsureTimers {

    @Test
    @DisplayName("접속 0이면 빈 방·유예 원소를 마감으로 걸고 유예 기록은 지금 방장·버전이다")
    void startsBothWhenEmpty() {
      openRoom(R1, U1, 0);

      EnsureResult result = repository.ensureTimers(R1, NOW);

      assertThat(result).isEqualTo(new EnsureResult(false, true, true));
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 60_000));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + 60_000));
      assertThat(hash(PresenceRedisKeys.hostGrace(R1)))
          .containsEntry("absentHost", U1.toString())
          .containsEntry("hostVersion", "0")
          .containsEntry("held", "0");
    }

    @Test
    @DisplayName("방장이 접속해 있으면 색인만 더하고 원소는 걸지 않는다")
    void onlyIndexesWhenHostConnected() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U1, I1, NOW);
      redis.delete(PresenceRedisKeys.TIMERS);
      redis.delete(PresenceRedisKeys.ROOMS);

      EnsureResult result = repository.ensureTimers(R1, NOW);

      assertThat(result).isEqualTo(new EnsureResult(false, false, false));
      assertThat(redis.opsForZSet().range(PresenceRedisKeys.TIMERS, 0, -1)).isEmpty();
      assertThat(redis.opsForSet().members(PresenceRedisKeys.ROOMS)).containsExactly(R1);
    }

    @Test
    @DisplayName("보류 중이면 그대로 둔다")
    void keepsHeldGrace() {
      openRoom(R1, U1, 0);
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.hostGrace(R1),
              Map.of("absentHost", U1.toString(), "hostVersion", "0", "held", "1"));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(R1), T + 10_000);

      EnsureResult result = repository.ensureTimers(R1, NOW);

      assertThat(result.graceStarted()).isFalse();
      assertThat(result.emptyStarted()).isFalse();
      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).containsEntry("held", "1");
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 10_000));
    }

    @Test
    @DisplayName("유예 기록이 지금 방장과 어긋나고 지금 방장이 접속해 있으면 기록과 원소를 지운다")
    void clearsStaleGrace() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U1, I1, NOW);
      redis
          .opsForHash()
          .putAll(
              PresenceRedisKeys.hostGrace(R1),
              Map.of("absentHost", U9.toString(), "hostVersion", "0", "held", "0"));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.GRACE.member(R1), T + 5000);

      repository.ensureTimers(R1, NOW);

      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
    }

    @Test
    @DisplayName("방 상태가 없으면 ABSENT이고 쓰지 않는다")
    void reportsAbsentRoom() {
      EnsureResult result = repository.ensureTimers(R3, NOW);

      assertThat(result.roomAbsent()).isTrue();
      assertThat(redis.keys("cowatch:presence:*")).isEmpty();
    }
  }

  @Nested
  @DisplayName("방 키 청소")
  class PurgeRoom {

    @Test
    @DisplayName("끝난 방의 키 다섯·복구 표시·원소 셋·복구 원소·색인·서버 색인의 쌍을 지우고 잠금 두 키는 남긴다")
    void purgesEndedRoom() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U2, I1, NOW);
      repository.add(R1, "c2", U3, "cw-000000000002", NOW);
      repository.add(R2, "c3", U3, I1, NOW);
      openRoom(R2, U1, 0);
      repository.add(R2, "c3", U3, I1, NOW);
      repository.memberInit(R1, 0);
      redis.opsForSet().add(PresenceRedisKeys.published(R1), U2.toString());
      redis.opsForHash().put(PresenceRedisKeys.hostGrace(R1), "absentHost", U1.toString());
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.GRACE.member(R1), T);
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(R1), T);
      redis.opsForHash().put(PresenceRedisKeys.hostStale(R1), "0", U1.toString());
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.STALE.member(R1), T);
      redis.opsForValue().set(PresenceRedisKeys.timerLock(R1), "token");
      redis.opsForValue().set(PresenceRedisKeys.viewerCountLock(R1), I1);
      redis.delete(PresenceRedisKeys.roomInfo(R1));

      assertThat(repository.purgeRoom(R1)).isEqualTo(PurgeResult.PURGED);

      for (String key :
          List.of(
              PresenceRedisKeys.users(R1),
              PresenceRedisKeys.conns(R1),
              PresenceRedisKeys.hostGrace(R1),
              PresenceRedisKeys.published(R1),
              PresenceRedisKeys.memberVersion(R1),
              PresenceRedisKeys.hostStale(R1))) {
        assertThat(redis.hasKey(key)).as(key).isFalse();
      }
      assertThat(redis.opsForZSet().range(PresenceRedisKeys.TIMERS, 0, -1))
          .containsExactly(TimerKind.VC.member(R2));
      assertThat(redis.opsForSet().members(PresenceRedisKeys.ROOMS)).containsExactly(R2);
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceConns(I1)))
          .containsExactly(R2 + "|c3");
      assertThat(redis.hasKey(PresenceRedisKeys.instanceConns("cw-000000000002"))).isFalse();
      assertThat(redis.hasKey(PresenceRedisKeys.timerLock(R1))).isTrue();
      assertThat(redis.hasKey(PresenceRedisKeys.viewerCountLock(R1))).isTrue();
    }

    @Test
    @DisplayName("방이 다시 열려 있으면 SKIPPED이고 지우지 않는다")
    void skipsReopenedRoom() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U2, I1, NOW);
      List<String> before = new ArrayList<>(redis.keys("cowatch:*"));

      assertThat(repository.purgeRoom(R1)).isEqualTo(PurgeResult.SKIPPED);
      assertThat(redis.keys("cowatch:*")).containsExactlyInAnyOrderElementsOf(before);
    }
  }

  /**
   * 채팅 전용 연결 — 웹에서 연 연결은 채팅 전용 집계(web-users·web-conns·서버 채팅 전용 색인)에만 더하고 빼며, 방장 후보·방장 부재·빈 방 판정은 확장
   * 연결 집계만 읽는다. 표시 이름의 {@code FDH-344 케이스 n}은 {@code
   * yris-docs/story/fdh-344-확장-없이-채팅-참여/fdh-345-웹-연결-따로-세기/spec.md} §4 케이스 표 번호다.
   */
  @Nested
  @DisplayName("채팅 전용 연결")
  class ChatOnlyConnections {

    /** 판정이 읽는 쪽 — 확장 연결 집계·유예 기록·빈 방·유예 원소·서버 색인. */
    private Map<String, Object> judged(String roomId) {
      Map<String, Object> state = new HashMap<>();
      state.put("users", hash(PresenceRedisKeys.users(roomId)));
      state.put("conns", hash(PresenceRedisKeys.conns(roomId)));
      state.put("host-grace", hash(PresenceRedisKeys.hostGrace(roomId)));
      state.put("empty", timer(TimerKind.EMPTY, roomId));
      state.put("grace", timer(TimerKind.GRACE, roomId));
      state.put("index", redis.opsForSet().members(PresenceRedisKeys.instanceConns(I1)));
      return state;
    }

    @Test
    @DisplayName(
        "FDH-344 케이스 1 — 사용자의 첫 채팅 전용 연결은 web-conns·web-users·서버 채팅 전용 색인·방 색인에 쓰고 확인 발행을 예약하며,"
            + " 확장 연결 집계·유예 기록·빈 방 원소는 그대로다")
    void addsFirstChatOnlyConnection() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U1, I1, NOW);
      redis.delete(List.of(PresenceRedisKeys.TIMERS, PresenceRedisKeys.ROOMS));
      Map<String, Object> before = judged(R1);

      WebAddResult result = repository.addWeb(R1, "w1", U2, I1, NOW);

      assertThat(result).isEqualTo(new WebAddResult(AddResult.Outcome.ADDED, true));
      assertThat(hash(PresenceRedisKeys.webConns(R1)))
          .containsExactly(Map.entry("w1", U2 + "|" + I1));
      assertThat(hash(PresenceRedisKeys.webUsers(R1)))
          .containsExactly(Map.entry(U2.toString(), "1"));
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceWebConns(I1)))
          .containsExactly(R1 + "|w1");
      assertThat(repository.instanceWebPairs(I1)).containsExactly(new InstancePair(R1, "w1"));
      assertThat(repository.instancePairs(I1)).containsExactly(new InstancePair(R1, "e1"));
      assertThat(redis.opsForSet().members(PresenceRedisKeys.ROOMS)).containsExactly(R1);
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 1000));
      assertThat(judged(R1)).isEqualTo(before);
    }

    @Test
    @DisplayName(
        "FDH-344 케이스 2 — 같은 쌍을 다시 더하면 EXISTS이고 값은 그대로이며, 방 상태가 없는 방에 더하면 ROOM_ABSENT이고 아무 키도 생기지 않는다")
    void keepsExistingPairAndSkipsEndedRoom() {
      openRoom(R1, U1, 0);
      repository.addWeb(R1, "w1", U2, I1, NOW);
      redis.delete(PresenceRedisKeys.TIMERS);
      Map<String, Object> before = dump();

      assertThat(repository.addWeb(R1, "w1", U2, I1, at(5000)))
          .isEqualTo(new WebAddResult(AddResult.Outcome.EXISTS, false));
      assertThat(dump()).isEqualTo(before);

      assertThat(repository.addWeb(R2, "w2", U3, I1, NOW))
          .isEqualTo(new WebAddResult(AddResult.Outcome.ROOM_ABSENT, false));
      assertThat(dump()).isEqualTo(before);
    }

    @Test
    @DisplayName("FDH-344 케이스 3 — 확장 연결이 없어 빈 방 원소가 걸린 방에 채팅 전용 연결이 더해져도 빈 방 원소 점수는 그대로다")
    void keepsEmptyTimer() {
      openRoom(R1, U1, 0);
      repository.ensureTimers(R1, NOW);

      repository.addWeb(R1, "w2", U2, I1, at(10_000));

      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 60_000));
      assertThat(hash(PresenceRedisKeys.users(R1))).isEmpty();
    }

    @Test
    @DisplayName(
        "FDH-344 케이스 4 — 유예 중인 방장의 채팅 전용 연결은 유예 기록·원소를 지우지 않고, 보류 중 첫 채팅 전용 연결은 해소 대상을 적지 않으며"
            + " 유예 원소도 걸지 않는다")
    void keepsGraceAndHold() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U1, I1, NOW);
      repository.remove(R1, "e1", I1, NOW);
      Map<Object, Object> grace = hash(PresenceRedisKeys.hostGrace(R1));
      assertThat(grace).containsEntry("absentHost", U1.toString());

      repository.addWeb(R1, "w1", U1, I1, at(10_000));

      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).isEqualTo(grace);
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + 60_000));

      assertThat(repository.hold(R1, U1, 0, at(60_001))).isEqualTo(HoldResult.HELD);
      Map<Object, Object> held = hash(PresenceRedisKeys.hostGrace(R1));

      repository.addWeb(R1, "w2", U2, I1, at(65_000));

      assertThat(hash(PresenceRedisKeys.hostGrace(R1)))
          .isEqualTo(held)
          .containsEntry("held", "1")
          .doesNotContainKey("resolveTo");
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
    }

    @Test
    @DisplayName(
        "FDH-344 케이스 5 — 같은 사용자의 채팅 전용 연결 둘을 차례로 빼면 마지막에서만 web-users 필드가 빠지고 확인 발행을 예약하며,"
            + " 빈 방·유예 원소는 생기지 않는다")
    void removesLastChatOnlyConnection() {
      openRoom(R1, U1, 0);
      repository.addWeb(R1, "w1", U2, I1, NOW);
      repository.addWeb(R1, "w2", U2, I1, NOW);
      redis.delete(PresenceRedisKeys.TIMERS);

      assertThat(repository.removeWeb(R1, "w1", I1, at(5000)))
          .isEqualTo(new WebRemoveResult(RemoveResult.Outcome.REMOVED, false));
      assertThat(hash(PresenceRedisKeys.webUsers(R1)))
          .containsExactly(Map.entry(U2.toString(), "1"));
      assertThat(timer(TimerKind.VC, R1)).isNull();

      assertThat(repository.removeWeb(R1, "w2", I1, at(5000)))
          .isEqualTo(new WebRemoveResult(RemoveResult.Outcome.REMOVED, true, NOW));
      assertThat(hash(PresenceRedisKeys.webUsers(R1))).isEmpty();
      assertThat(hash(PresenceRedisKeys.webConns(R1))).isEmpty();
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceWebConns(I1))).isEmpty();
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 6000));
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
    }

    @Test
    @DisplayName("FDH-344 케이스 6 — 확장 연결을 채팅 전용 제거로, 채팅 전용 연결을 확장 제거로 빼면 둘 다 ABSENT이고 어느 키도 바뀌지 않는다")
    void ignoresOtherKind() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U1, I1, NOW);
      repository.addWeb(R1, "w1", U2, I1, NOW);
      redis.delete(PresenceRedisKeys.TIMERS);
      Map<String, Object> before = dump();

      assertThat(repository.removeWeb(R1, "e1", I1, at(5000)))
          .isEqualTo(new WebRemoveResult(RemoveResult.Outcome.ABSENT, false));
      assertThat(repository.remove(R1, "w1", I1, at(5000)).outcome())
          .isEqualTo(RemoveResult.Outcome.ABSENT);

      assertThat(dump()).isEqualTo(before);
    }

    @Test
    @DisplayName("FDH-344 케이스 7 — 방장의 채팅 전용 연결이 남아도 마지막 확장 연결이 빠지면 끊긴 때 + 60초로 유예를 건다")
    void startsGraceDespiteChatOnlyConnection() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U1, I1, NOW);
      repository.addWeb(R1, "w1", U1, I1, NOW);

      RemoveResult result = repository.remove(R1, "e1", I1, at(10_000));

      assertThat(result.graceStarted()).isTrue();
      assertThat(hash(PresenceRedisKeys.hostGrace(R1)))
          .containsEntry("absentHost", U1.toString())
          .containsEntry("hostVersion", "0")
          .containsEntry("held", "0");
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + 70_000));
    }

    @Test
    @DisplayName("FDH-344 케이스 8 — 채팅 전용 연결이 남아도 마지막 확장 연결이 빠지면 끊긴 때 + 60초로 빈 방 원소를 건다")
    void startsEmptyDespiteChatOnlyConnections() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U3, I1, NOW);
      repository.addWeb(R1, "w1", U2, I1, NOW);
      repository.addWeb(R1, "w2", U4, I1, NOW);

      RemoveResult result = repository.remove(R1, "e1", I1, at(10_000));

      assertThat(result.emptyStarted()).isTrue();
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 70_000));
    }

    @Test
    @DisplayName("FDH-344 케이스 9 — 위임 후보는 확장 연결만이다 — 먼저 들어온 채팅 전용 사용자는 후보가 아니다")
    void candidatesAreExtensionOnly() {
      openRoom(R1, U1, 0);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U1.toString(), 100);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U2.toString(), 200);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U3.toString(), 300);
      repository.addWeb(R1, "w2", U2, I1, NOW);
      repository.add(R1, "e3", U3, I1, NOW);

      CandidateRead read = repository.candidates(R1, U1, null);

      assertThat(read.candidates()).extracting(Candidate::userId).containsExactly(U3);
    }

    @Test
    @DisplayName(
        "FDH-344 케이스 10 — 참여자 변화분은 확장·채팅 전용 연결의 합집합을 접속으로 본다 — 두 쪽에 다 있는 사용자는 한 번이고,"
            + " 채팅 전용 연결만 빠진 사용자는 left다")
    void memberDiffUsesUnion() {
      openRoom(R1, U1, 0);
      repository.memberInit(R1, 0);
      repository.add(R1, "e1", U1, I1, NOW);
      repository.addWeb(R1, "w1", U1, I1, NOW);
      repository.addWeb(R1, "w2", U2, I1, NOW);

      MemberDiff first = repository.memberDiff(R1, NOW);

      assertThat(first.outcome()).isEqualTo(MemberDiff.Outcome.CHANGED);
      assertThat(first.joined()).containsExactlyInAnyOrder(U1, U2);
      assertThat(first.viewerCount()).isEqualTo(2);
      assertThat(redis.opsForSet().members(PresenceRedisKeys.published(R1)))
          .containsExactlyInAnyOrder(U1.toString(), U2.toString());

      repository.removeWeb(R1, "w2", I1, at(1000));
      MemberDiff second = repository.memberDiff(R1, at(3000));

      assertThat(second.outcome()).isEqualTo(MemberDiff.Outcome.CHANGED);
      assertThat(second.joined()).isEmpty();
      assertThat(second.left()).containsExactly(U2);
      assertThat(second.viewerCount()).isEqualTo(1);
    }

    @Test
    @DisplayName(
        "FDH-344 케이스 11 — 접속 조회의 사용자·수·접속 여부는 두 집계의 합집합이고(두 쪽에 다 있는 사용자는 한 번), 방 상태가 없으면 빈 집합·0·접속 아님이다")
    void queryUsesUnion() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U1, I1, NOW);
      repository.addWeb(R1, "w2", U2, I1, NOW);

      assertThat(repository.viewerCount(R1)).isEqualTo(2);
      assertThat(repository.connectedUsers(R1)).containsExactlyInAnyOrder(U1, U2);
      assertThat(repository.isConnected(R1, U2)).isTrue();
      assertThat(repository.isConnected(R1, U9)).isFalse();

      repository.addWeb(R1, "w1", U1, I1, NOW);

      assertThat(repository.viewerCount(R1)).isEqualTo(2);
      assertThat(repository.connectedUsers(R1)).containsExactlyInAnyOrder(U1, U2);

      redis.delete(PresenceRedisKeys.roomInfo(R1));

      assertThat(repository.viewerCount(R1)).isZero();
      assertThat(repository.connectedUsers(R1)).isEmpty();
      assertThat(repository.isConnected(R1, U2)).isFalse();
    }

    @Test
    @DisplayName(
        "FDH-344 케이스 12 — 생존 점수가 없는 서버의 채팅 전용 쌍만 그 서버 채팅 전용 색인에서도 지우고, 사용자의 마지막 채팅 전용 연결이면"
            + " 확인 발행을 예약한다 — 생존 중이거나 점수가 오래된 서버의 쌍은 두고, 방 상태가 없으면 ABSENT이고 쓰지 않는다")
    void removesOrphanedChatOnlyPairs() {
      String dead = "cw-000000000003";
      String stale = "cw-000000000008";
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, I1, T);
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, stale, T - 40_000);
      openRoom(R1, U1, 0);
      repository.addWeb(R1, "w1", U2, I1, NOW);
      repository.addWeb(R1, "w3", U3, dead, NOW);
      repository.addWeb(R1, "w8", U4, stale, NOW);
      redis.delete(PresenceRedisKeys.TIMERS);

      OrphanResult result = repository.removeOrphanWebConns(R1, NOW);

      assertThat(result).isEqualTo(new OrphanResult(false, 1));
      assertThat(hash(PresenceRedisKeys.webConns(R1))).containsOnlyKeys("w1", "w8");
      assertThat(hash(PresenceRedisKeys.webUsers(R1)))
          .containsOnly(Map.entry(U2.toString(), "1"), Map.entry(U4.toString(), "1"));
      assertThat(redis.hasKey(PresenceRedisKeys.instanceWebConns(dead))).isFalse();
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceWebConns(I1)))
          .containsExactly(R1 + "|w1");
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 1000));
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();

      Map<String, Object> before = dump();
      assertThat(repository.removeOrphanWebConns(R3, NOW).roomAbsent()).isTrue();
      assertThat(dump()).isEqualTo(before);
    }

    @Test
    @DisplayName(
        "FDH-344 케이스 13 — 끝난 방 키 청소는 채팅 전용 키 둘과 서버별 채팅 전용 색인의 그 방 원소도 지우고, 방이 다시 열려 있으면 SKIPPED이고"
            + " 그대로다")
    void purgesChatOnlyKeys() {
      String other = "cw-000000000002";
      openRoom(R1, U1, 0);
      openRoom(R2, U1, 0);
      repository.add(R1, "e1", U1, I1, NOW);
      repository.addWeb(R1, "w2", U2, I1, NOW);
      repository.addWeb(R1, "w3", U3, other, NOW);
      repository.addWeb(R2, "w4", U4, I1, NOW);
      Map<String, Object> reopened = dump();

      assertThat(repository.purgeRoom(R1)).isEqualTo(PurgeResult.SKIPPED);
      assertThat(dump()).isEqualTo(reopened);

      redis.delete(PresenceRedisKeys.roomInfo(R1));

      assertThat(repository.purgeRoom(R1)).isEqualTo(PurgeResult.PURGED);
      for (String key :
          List.of(
              PresenceRedisKeys.users(R1),
              PresenceRedisKeys.conns(R1),
              PresenceRedisKeys.webUsers(R1),
              PresenceRedisKeys.webConns(R1))) {
        assertThat(redis.hasKey(key)).as(key).isFalse();
      }
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceConns(I1))).isEmpty();
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceWebConns(I1)))
          .containsExactly(R2 + "|w4");
      assertThat(redis.hasKey(PresenceRedisKeys.instanceWebConns(other))).isFalse();
    }
  }

  @Nested
  @DisplayName("첫 연결 시각(FDH-352)")
  class FirstConnection {

    private Map<Object, Object> since(String roomId) {
      return hash(PresenceRedisKeys.since(roomId));
    }

    @Test
    @DisplayName("케이스 21 — 확장 연결 하나가 들어왔다 빠지면 들어온 시각을 돌려주고 지운다")
    void returnsSinceOnLastExtension() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U2, I1, NOW);

      assertThat(since(R1)).containsExactly(Map.entry(U2.toString(), Long.toString(T)));

      RemoveResult result = repository.remove(R1, "e1", I1, at(60_000));

      assertThat(result.firstConnectedAt()).isEqualTo(NOW);
      assertThat(since(R1)).isEmpty();
    }

    @Test
    @DisplayName("같은 사용자의 둘째 확장 연결은 첫 연결 시각을 덮지 않고, 첫 연결이 빠져도 꺼내지 않는다")
    void keepsSinceAcrossSecondDevice() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U2, I1, NOW);
      repository.add(R1, "e2", U2, I1, at(5_000));

      assertThat(repository.remove(R1, "e1", I1, at(10_000)).firstConnectedAt()).isNull();
      assertThat(since(R1)).containsExactly(Map.entry(U2.toString(), Long.toString(T)));
      assertThat(repository.remove(R1, "e2", I1, at(20_000)).firstConnectedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("케이스 22 — 확장 + 채팅 전용 연결에서 확장만 빠지면 시각을 남기고, 채팅 전용까지 빠질 때 확장 연결 시각을 돌려준다")
    void spansBothKinds() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U2, I1, NOW);
      repository.addWeb(R1, "w1", U2, I1, at(5_000));

      assertThat(since(R1)).containsExactly(Map.entry(U2.toString(), Long.toString(T)));
      assertThat(repository.remove(R1, "e1", I1, at(10_000)).firstConnectedAt()).isNull();
      assertThat(since(R1)).containsExactly(Map.entry(U2.toString(), Long.toString(T)));

      assertThat(repository.removeWeb(R1, "w1", I1, at(30_000)))
          .isEqualTo(new WebRemoveResult(RemoveResult.Outcome.REMOVED, true, NOW));
      assertThat(since(R1)).isEmpty();
    }

    @Test
    @DisplayName("채팅 전용 연결이 먼저면 그 시각을 쓰고, 확장 연결이 마지막으로 빠질 때 돌려준다")
    void startsFromChatOnly() {
      openRoom(R1, U1, 0);
      repository.addWeb(R1, "w1", U2, I1, NOW);
      repository.add(R1, "e1", U2, I1, at(5_000));

      assertThat(repository.removeWeb(R1, "w1", I1, at(10_000)).firstConnectedAt()).isNull();
      assertThat(repository.remove(R1, "e1", I1, at(20_000)).firstConnectedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("케이스 24 — 기록 없이 마지막 연결이 빠지면 시각 없음이다")
    void returnsNullWithoutRecord() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U2, I1, NOW);
      repository.addWeb(R1, "w1", U3, I1, NOW);
      redis.delete(PresenceRedisKeys.since(R1));

      assertThat(repository.remove(R1, "e1", I1, at(1_000)).firstConnectedAt()).isNull();
      assertThat(repository.removeWeb(R1, "w1", I1, at(1_000)).firstConnectedAt()).isNull();
    }

    @Test
    @DisplayName("남아 있던 옛 시각은 다음 첫 연결이 덮어쓴다")
    void overwritesStaleRecord() {
      openRoom(R1, U1, 0);
      redis.opsForHash().put(PresenceRedisKeys.since(R1), U2.toString(), "1");

      repository.add(R1, "e1", U2, I1, NOW);

      assertThat(since(R1)).containsExactly(Map.entry(U2.toString(), Long.toString(T)));
    }

    @Test
    @DisplayName("케이스 25 — 방 키 청소가 첫 연결 시각도 지운다")
    void purgedWithRoom() {
      openRoom(R1, U1, 0);
      repository.add(R1, "e1", U2, I1, NOW);
      redis.delete(PresenceRedisKeys.roomInfo(R1));

      assertThat(repository.purgeRoom(R1)).isEqualTo(PurgeResult.PURGED);

      assertThat(redis.hasKey(PresenceRedisKeys.since(R1))).isFalse();
    }
  }

  /**
   * 비회원 — 비회원 토큰의 확장 연결은 비회원 표시에 적히고, 빈 방 판정·방장 후보·보류 해소는 확장으로 연결한 회원만 센다. 빈 방 원소가 걸린 동안은 참여자 변화분이
   * 그 마감을 곧 끝남으로 싣는다.
   */
  @Nested
  @DisplayName("비회원 연결")
  class Guests {

    private static final String DEAD = "cw-000000000008";

    @Test
    @DisplayName("비회원 연결은 빈 방 원소를 지우지 않고 회원 연결은 지운다")
    void onlyMembersClearEmptyTimer() {
      openRoom(R1, U1, 0);
      repository.ensureTimers(R1, NOW);
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 60_000));

      repository.add(R1, "g1", U9, true, I1, at(1_000));

      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 60_000));
      assertThat(redis.opsForSet().members(PresenceRedisKeys.guests(R1)))
          .containsExactly(U9.toString());
      assertThat(repository.closingAt(R1)).contains(Instant.ofEpochMilli(T + 60_000));

      repository.add(R1, "c2", U2, false, I1, at(2_000));

      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(repository.closingAt(R1)).isEmpty();
    }

    @Test
    @DisplayName("회원이 모두 나가면 비회원 연결이 남아도 빈 방 원소를 걸고, 판정은 남은 비회원 수와 함께 PROCEED다")
    void startsEmptyWhenOnlyGuestsRemain() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U1, false, I1, NOW);
      repository.add(R1, "g1", U9, true, I1, NOW);

      RemoveResult removed = repository.remove(R1, "c1", I1, at(1_000));

      assertThat(removed.emptyStarted()).isTrue();
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 61_000));
      assertThat(repository.emptyClaim(R1, at(61_000)))
          .isEqualTo(new EmptyClaim(EmptyClaim.Outcome.PROCEED, Long.toString(T + 61_000), 1));
    }

    @Test
    @DisplayName("비회원이 나가도 회원이 남아 있으면 빈 방 원소를 걸지 않는다")
    void guestLeavingKeepsRoomWithMember() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U1, false, I1, NOW);
      repository.add(R1, "g1", U9, true, I1, NOW);

      repository.remove(R1, "g1", I1, at(1_000));

      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    }

    @Test
    @DisplayName("타이머 확인은 비회원만 접속한 방에 빈 방 원소를 건다")
    void ensureCountsMembersOnly() {
      openRoom(R1, U1, 0);
      repository.add(R1, "g1", U9, true, I1, NOW);
      redis.delete(PresenceRedisKeys.TIMERS);

      assertThat(repository.ensureTimers(R1, NOW).emptyStarted()).isTrue();
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 60_000));
    }

    @Test
    @DisplayName("주인 없는 쌍과 죽은 서버를 정리해 비회원만 남으면 빈 방 원소를 건다")
    void cleanupsCountMembersOnly() {
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, I1, T);
      openRoom(R1, U1, 0);
      repository.add(R1, "g1", U9, true, I1, NOW);
      repository.add(R1, "c7", U2, false, "cw-000000000009", NOW);
      openRoom(R2, U1, 0);
      repository.add(R2, "g2", U9, true, I1, NOW);
      repository.add(R2, "c8", U3, false, DEAD, NOW);
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, DEAD, T - 40_000);
      redis.delete(PresenceRedisKeys.TIMERS);

      repository.removeOrphanConns(R1, NOW);
      repository.deadInstance(DEAD, NOW);

      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 60_000));
      assertThat(timer(TimerKind.EMPTY, R2)).isEqualTo((double) (T - 40_000 + 60_000));
    }

    @Test
    @DisplayName("후보 읽기는 비회원을 빼고, 비회원 해소 대상은 접속으로 알리지 않는다")
    void candidatesExcludeGuests() {
      openRoom(R1, U1, 0);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U2.toString(), 100);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U3.toString(), 200);
      redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), U9.toString(), 300);
      repository.add(R1, "g2", U2, true, I1, NOW);
      repository.add(R1, "c3", U3, false, I1, NOW);
      repository.add(R1, "g9", U9, true, I1, NOW);

      CandidateRead read = repository.candidates(R1, U1, U9);

      assertThat(read.candidates()).extracting(Candidate::userId).containsExactly(U3);
      assertThat(read.resolveToConnected()).isFalse();
    }

    @Test
    @DisplayName("비회원 연결만 남았으면 보류하고, 보류 중 비회원이 들어와도 그대로이며 회원이 들어오면 해소 대상으로 적는다")
    void holdsWithGuestsAndResolvesToMember() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U1, false, I1, NOW);
      repository.add(R1, "g9", U9, true, I1, NOW);
      repository.remove(R1, "c1", I1, NOW);

      assertThat(repository.hold(R1, U1, 0, at(60_001))).isEqualTo(HoldResult.HELD);

      repository.add(R1, "g4", U4, true, I1, at(61_000));

      assertThat(hash(PresenceRedisKeys.hostGrace(R1)))
          .containsEntry("held", "1")
          .doesNotContainKey("resolveTo");
      assertThat(timer(TimerKind.GRACE, R1)).isNull();

      repository.add(R1, "c2", U2, false, I1, at(62_000));

      assertThat(hash(PresenceRedisKeys.hostGrace(R1))).containsEntry("resolveTo", U2.toString());
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + 62_000));
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    }

    @Test
    @DisplayName("참여자 변화분은 빈 방 마감이 걸리고 풀릴 때 버전을 올려 그 마감을 싣는다")
    void memberDiffCarriesClosingAt() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U1, false, I1, NOW);
      repository.add(R1, "g9", U9, true, I1, NOW);
      MemberDiff first = repository.memberDiff(R1, NOW);
      assertThat(first.closingAt()).isNull();

      repository.remove(R1, "c1", I1, at(1_000));
      MemberDiff closing = repository.memberDiff(R1, at(2_000));

      assertThat(closing.outcome()).isEqualTo(MemberDiff.Outcome.CHANGED);
      assertThat(closing.version()).isEqualTo(first.version() + 1);
      assertThat(closing.left()).containsExactly(U1);
      assertThat(closing.closingAt()).isEqualTo(Instant.ofEpochMilli(T + 61_000));
      MemberDiff same = repository.memberDiff(R1, at(3_000));
      assertThat(same.outcome()).isEqualTo(MemberDiff.Outcome.UNCHANGED);
      assertThat(same.closingAt()).isEqualTo(Instant.ofEpochMilli(T + 61_000));

      repository.add(R1, "c2", U2, false, I1, at(4_000));
      MemberDiff reopened = repository.memberDiff(R1, at(5_000));

      assertThat(reopened.outcome()).isEqualTo(MemberDiff.Outcome.CHANGED);
      assertThat(reopened.joined()).containsExactly(U2);
      assertThat(reopened.closingAt()).isNull();
    }

    @Test
    @DisplayName("들고 나는 사람이 없어도 빈 방 마감만 바뀌면 버전을 올린다 — 채팅 전용 연결이 남은 회원이 확장을 닫은 경우")
    void closingAloneBumpsVersion() {
      openRoom(R1, U1, 0);
      repository.add(R1, "c1", U1, false, I1, NOW);
      repository.addWeb(R1, "w1", U1, I1, NOW);
      MemberDiff first = repository.memberDiff(R1, NOW);

      repository.remove(R1, "c1", I1, at(1_000));
      MemberDiff closing = repository.memberDiff(R1, at(2_000));

      assertThat(closing.outcome()).isEqualTo(MemberDiff.Outcome.CHANGED);
      assertThat(closing.version()).isEqualTo(first.version() + 1);
      assertThat(closing.joined()).isEmpty();
      assertThat(closing.left()).isEmpty();
      assertThat(closing.closingAt()).isEqualTo(Instant.ofEpochMilli(T + 61_000));
    }

    @Test
    @DisplayName("방 키 청소는 비회원 표시도 지운다")
    void purgesGuestMarks() {
      openRoom(R1, U1, 0);
      repository.add(R1, "g9", U9, true, I1, NOW);
      redis.delete(PresenceRedisKeys.roomInfo(R1));

      assertThat(repository.purgeRoom(R1)).isEqualTo(PurgeResult.PURGED);
      assertThat(redis.hasKey(PresenceRedisKeys.guests(R1))).isFalse();
    }
  }
}
