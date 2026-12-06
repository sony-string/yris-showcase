package com.yris.cowatch.common.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

/**
 * core 닉네임 해소기 — 캐시 신선도·「없음」 캐시·100명 조각·연속 실패 차단·이전 값·해석할 수 없는 캐시 값·예외를 던지지 않음.
 *
 * <p>캐시는 실제 Redis 컨테이너에 두고, core는 가짜 전송 계층으로 대신한다. 시계는 테스트가 옮긴다. Redis의 1시간 보관 만료는 시계로 당길 수 없어 키
 * 삭제로 대신한다.
 */
class CoreDisplayNameResolverTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final UUID LATE = UUID.fromString("00000000-0000-7000-8000-000000000003");

  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate redis;

  private MutableClock clock;
  private FakeCore core;
  private CoreDisplayNameResolver resolver;

  @BeforeAll
  static void connect() {
    connectionFactory =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(
                TestcontainersConfiguration.redisHost(), TestcontainersConfiguration.redisPort()));
    connectionFactory.afterPropertiesSet();
    connectionFactory.start();
    redis = new StringRedisTemplate(connectionFactory);
  }

  @AfterAll
  static void disconnect() {
    connectionFactory.destroy();
  }

  @BeforeEach
  void setUp() {
    redis.getConnectionFactory().getConnection().serverCommands().flushAll();
    clock = new MutableClock(Instant.parse("2026-09-30T00:00:00Z"));
    core = new FakeCore();
    resolver =
        new CoreDisplayNameResolver(
            redis, new CoreProfileClient("http://core.test", core, JSON), JSON, clock);
  }

  @Test
  @DisplayName("core 응답에 없는 사용자는 결과에서 빠진다 — 호출자가 닉네임을 null로 낸다")
  void omitsUserCoreDoesNotReturn() {
    core.missing.add(HOST);

    Map<UUID, com.yris.cowatch.common.profile.DisplayName> names =
        resolver.resolve(Set.of(HOST, GUEST));

    assertThat(names).containsOnlyKeys(GUEST);
  }

  @Nested
  @DisplayName("비회원")
  class Guests {

    private static final UUID VISITOR = UUID.fromString("00000000-0000-7000-8000-0000000000aa");

    @Test
    @DisplayName("명부에 있는 비회원은 core에 묻지 않고 명부의 이름으로 푼다 — 회원만 core로 간다")
    void resolvesGuestsFromDirectory() {
      new GuestDirectory(redis, JSON)
          .remember(new com.yris.cowatch.common.profile.DisplayName(VISITOR, "졸린고양이", "004213"));

      Map<UUID, com.yris.cowatch.common.profile.DisplayName> names =
          resolver.resolve(Set.of(HOST, VISITOR));

      assertThat(names.get(VISITOR))
          .isEqualTo(new com.yris.cowatch.common.profile.DisplayName(VISITOR, "졸린고양이", "004213"));
      assertThat(names).containsKey(HOST);
      assertThat(core.calls).containsExactly(List.of(HOST));
    }

    @Test
    @DisplayName("비회원만 물으면 core를 한 번도 부르지 않고 「없음」 캐시도 남기지 않는다")
    void neverCallsCoreForGuestsOnly() {
      new GuestDirectory(redis, JSON)
          .remember(new com.yris.cowatch.common.profile.DisplayName(VISITOR, "졸린고양이", "004213"));

      resolver.resolve(Set.of(VISITOR));
      resolver.resolve(Set.of(VISITOR));

      assertThat(core.calls).isEmpty();
      assertThat(redis.hasKey(key(VISITOR))).isFalse();
    }

    @Test
    @DisplayName("방 안의 이름은 그 방 이름을 명부보다 먼저 보고, 그 방 이름이 없는 비회원은 명부의 이름이며 회원만 core로 간다")
    void resolvesRoomNameBeforeDirectory() {
      String roomA = "r_00000000000070008000000000000101";
      String roomB = "r_00000000000070008000000000000102";
      new GuestDirectory(redis, JSON)
          .remember(new com.yris.cowatch.common.profile.DisplayName(VISITOR, "졸린고양이", "004213"));
      new GuestRoomNames(redis, JSON)
          .keep(roomA, new com.yris.cowatch.common.profile.DisplayName(VISITOR, "신난펭귄", "120002"));

      Map<UUID, com.yris.cowatch.common.profile.DisplayName> inA =
          resolver.resolve(roomA, Set.of(HOST, VISITOR));
      Map<UUID, com.yris.cowatch.common.profile.DisplayName> inB =
          resolver.resolve(roomB, Set.of(VISITOR));

      assertThat(inA.get(VISITOR))
          .isEqualTo(new com.yris.cowatch.common.profile.DisplayName(VISITOR, "신난펭귄", "120002"));
      assertThat(inA).containsKey(HOST);
      assertThat(inB.get(VISITOR))
          .isEqualTo(new com.yris.cowatch.common.profile.DisplayName(VISITOR, "졸린고양이", "004213"));
      assertThat(core.calls).containsExactly(List.of(HOST));
    }

    @Test
    @DisplayName("방 이름을 읽지 못하면 비회원은 이름 없이 두고(방 사이에 공통인 명부 이름을 내지 않는다) 회원만 푼다")
    void leavesGuestsUnnamedWhenRoomNamesUnreadable() {
      new GuestDirectory(redis, JSON)
          .remember(new com.yris.cowatch.common.profile.DisplayName(VISITOR, "졸린고양이", "004213"));
      StringRedisTemplate broken = spy(redis);
      ValueOperations<String, String> values = spy(redis.opsForValue());
      doAnswer(
              invocation -> {
                Collection<String> keys = invocation.getArgument(0);
                if (keys.stream().anyMatch(key -> key.startsWith(GuestRoomNames.KEY_PREFIX))) {
                  throw new RedisConnectionFailureException("down");
                }
                return invocation.callRealMethod();
              })
          .when(values)
          .multiGet(anyCollection());
      when(broken.opsForValue()).thenReturn(values);
      CoreDisplayNameResolver unreadable =
          new CoreDisplayNameResolver(
              broken, new CoreProfileClient("http://core.test", core, JSON), JSON, clock);

      Map<UUID, com.yris.cowatch.common.profile.DisplayName> names =
          unreadable.resolve("r_00000000000070008000000000000101", Set.of(HOST, VISITOR));

      assertThat(names).containsOnlyKeys(HOST);
      assertThat(core.calls).containsExactly(List.of(HOST));
    }
  }

  @Nested
  @DisplayName("캐시")
  class Cache {

    @Test
    @DisplayName("10분 안의 두 번째 해소는 core를 부르지 않고, 10분이 지나면 다시 묻는다")
    void servesFreshEntries() {
      resolver.resolve(Set.of(HOST));
      clock.advance(Duration.ofMinutes(10).minusSeconds(1));

      assertThat(resolver.resolve(Set.of(HOST))).containsKey(HOST);
      assertThat(core.calls).hasSize(1);

      clock.advance(Duration.ofSeconds(1));
      resolver.resolve(Set.of(HOST));
      assertThat(core.calls).hasSize(2);
    }

    @Test
    @DisplayName("core가 돌려주지 않은 사용자도 「없음」으로 캐시해 10분 안에 다시 묻지 않는다")
    void cachesAbsence() {
      core.missing.add(HOST);
      resolver.resolve(Set.of(HOST));
      clock.advance(Duration.ofMinutes(5));

      assertThat(resolver.resolve(Set.of(HOST))).isEmpty();
      assertThat(core.calls).hasSize(1);
    }

    @Test
    @DisplayName("캐시한 사용자는 빼고 나머지만 core에 묻는다")
    void asksOnlyMissingUsers() {
      resolver.resolve(Set.of(HOST));

      resolver.resolve(Set.of(HOST, GUEST));

      assertThat(core.calls).containsExactly(List.of(HOST), List.of(GUEST));
    }
  }

  @Nested
  @DisplayName("100명 조각")
  class Batches {

    @Test
    @DisplayName("캐시에 없는 150명은 100명·50명 두 번에 나눠 묻는다")
    void splitsIntoHundreds() {
      Set<UUID> users = users(150);

      Map<UUID, com.yris.cowatch.common.profile.DisplayName> names = resolver.resolve(users);

      assertThat(core.calls).extracting(List::size).containsExactly(100, 50);
      assertThat(names).hasSize(150);
    }

    @Test
    @DisplayName("둘째 조각이 실패하면 첫 100명만 닉네임이 있고 나머지 50명은 빠진다")
    void keepsFirstChunkWhenSecondFails() {
      core.failOnCall.put(2, new HttpTimeoutException("slow"));

      Map<UUID, com.yris.cowatch.common.profile.DisplayName> names = resolver.resolve(users(150));

      assertThat(names.keySet()).containsExactlyInAnyOrderElementsOf(core.calls.get(0));
      assertThat(names).hasSize(100);
    }
  }

  @Nested
  @DisplayName("core 장애")
  class Outage {

    @Test
    @DisplayName("응답이 250ms 늦으면 닉네임 없이 WARN을 남기고 300ms 안에 돌아온다")
    void timesOutWithinBudget() throws IOException {
      AtomicLong delayMs = new AtomicLong();
      HttpServer server = slowCore(delayMs);
      try {
        CoreDisplayNameResolver overHttp =
            new CoreDisplayNameResolver(
                redis,
                new CoreProfileClient("http://127.0.0.1:" + server.getAddress().getPort(), JSON),
                JSON,
                clock);
        overHttp.resolve(Set.of(GUEST));
        delayMs.set(250);

        try (CapturedLogs logs = CapturedLogs.of(CoreDisplayNameResolver.class)) {
          long started = System.nanoTime();
          Map<UUID, com.yris.cowatch.common.profile.DisplayName> names =
              overHttp.resolve(Set.of(HOST));

          assertThat(Duration.ofNanos(System.nanoTime() - started))
              .isLessThanOrEqualTo(CoreProfileClient.CALL_BUDGET);
          assertThat(names).isEmpty();
          assertThat(logs.warnings()).singleElement().asString().contains("timedOut=true");
        }
      } finally {
        server.stop(0);
      }
    }

    @Test
    @DisplayName("core 호출이 연속 3번 시간을 넘긴 뒤 29초 안에는 캐시에 없는 사용자도 core를 부르지 않고 빼며, 30초가 지나면 다시 묻는다")
    void opensBreakerForThirtySeconds() {
      failCalls(1, 2, 3);
      for (int i = 0; i < 3; i++) {
        assertThat(resolver.resolve(Set.of(HOST))).isEmpty();
      }

      clock.advance(Duration.ofSeconds(29));
      assertThat(resolver.resolve(Set.of(GUEST))).isEmpty();
      assertThat(core.calls).hasSize(3);

      clock.advance(Duration.ofSeconds(1));
      assertThat(resolver.resolve(Set.of(GUEST))).containsKey(GUEST);
      assertThat(core.calls).hasSize(4);
    }

    @Test
    @DisplayName("차단 중에는 20분 전에 조회한 사용자도 core를 부르지 않고 이전 닉네임을 쓴다")
    void usesPreviousValueWhileOpen() {
      resolver.resolve(Set.of(HOST));
      clock.advance(Duration.ofMinutes(20));
      failCalls(2, 3, 4);
      for (int i = 0; i < 3; i++) {
        resolver.resolve(Set.of(LATE));
      }
      clock.advance(Duration.ofSeconds(10));

      assertThat(resolver.resolve(Set.of(HOST))).containsEntry(HOST, core.nameOf(HOST, 1));
      assertThat(core.calls).hasSize(4);
    }
  }

  @Nested
  @DisplayName("차단 셈")
  class BreakerCount {

    @Test
    @DisplayName(
        "연속 2번 실패(시간 초과 1·거부 뒤 재시도도 거부 1)로는 막지 않는다 — 실패한 두 호출의 사용자만 이전 값·null이고 다음 해소는 core를 부른다")
    void twoFailuresDoNotOpen() {
      resolver.resolve(Set.of(HOST));
      clock.advance(Duration.ofMinutes(20));
      core.failOnCall.put(2, new HttpTimeoutException("slow"));
      core.failOnCall.put(3, new ConnectException("refused"));
      core.failOnCall.put(4, new ConnectException("refused"));

      assertThat(resolver.resolve(Set.of(HOST))).containsEntry(HOST, core.nameOf(HOST, 1));
      assertThat(resolver.resolve(Set.of(GUEST))).isEmpty();
      assertThat(resolver.resolve(Set.of(LATE))).containsKey(LATE);

      assertThat(core.calls).hasSize(5);
    }

    @Test
    @DisplayName("셋째 연속 실패 뒤 29초 동안은 core를 부르지 않는다")
    void thirdFailureOpens() {
      failCalls(1, 2, 3);
      resolver.resolve(Set.of(HOST));
      resolver.resolve(Set.of(GUEST));
      resolver.resolve(Set.of(LATE));

      clock.advance(Duration.ofSeconds(29));
      resolver.resolve(Set.of(UUID.randomUUID()));

      assertThat(core.calls).hasSize(3);
    }

    @Test
    @DisplayName("실패·실패·성공·실패·실패 뒤에는 막지 않는다 — 성공이 셈을 0으로 되돌린다")
    void successResetsCount() {
      failCalls(1, 2, 4, 5);
      for (int i = 0; i < 5; i++) {
        resolver.resolve(Set.of(UUID.randomUUID()));
      }

      assertThat(resolver.resolve(Set.of(HOST))).containsKey(HOST);
      assertThat(core.calls).hasSize(6);
    }

    @Test
    @DisplayName("차단 30초가 끝난 뒤 첫 호출이 실패해도 다음 해소는 core를 부른다 — 차단 시작에 셈이 0이 된다")
    void countRestartsAfterBreaker() {
      failCalls(1, 2, 3, 4);
      for (int i = 0; i < 3; i++) {
        resolver.resolve(Set.of(UUID.randomUUID()));
      }
      clock.advance(Duration.ofSeconds(30));
      resolver.resolve(Set.of(GUEST));

      assertThat(resolver.resolve(Set.of(HOST))).containsKey(HOST);
      assertThat(core.calls).hasSize(5);
    }

    @Test
    @DisplayName("동시에 끝난 실패 6번은 차단을 정확히 두 번 건다 — 셈과 차단 판정이 한 번의 원자 갱신이다")
    void countsConcurrentFailuresAtomically() throws Exception {
      int threads = 6;
      CyclicBarrier together = new CyclicBarrier(threads);
      CoreDisplayNameResolver concurrent =
          new CoreDisplayNameResolver(
              redis,
              new CoreProfileClient(
                  "http://core.test",
                  (uri, timeout) -> {
                    try {
                      together.await(5, TimeUnit.SECONDS);
                    } catch (BrokenBarrierException | TimeoutException e) {
                      throw new IOException(e);
                    }
                    throw new HttpTimeoutException("slow");
                  },
                  JSON),
              JSON,
              clock);
      ExecutorService pool = Executors.newFixedThreadPool(threads);
      try (CapturedLogs logs = CapturedLogs.of(CoreDisplayNameResolver.class)) {
        List<Future<?>> done = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
          done.add(pool.submit(() -> concurrent.resolve(Set.of(UUID.randomUUID()))));
        }
        for (Future<?> future : done) {
          future.get(10, TimeUnit.SECONDS);
        }

        assertThat(logs.warnings()).hasSize(threads);
        assertThat(logs.warnings())
            .filteredOn(line -> line.contains("breakerOpened=true"))
            .hasSize(2);
      } finally {
        pool.shutdownNow();
      }
    }
  }

  @Nested
  @DisplayName("해석할 수 없는 캐시 값")
  class UnparsableCache {

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "{broken",
          "{\"displayName\":null}",
          "{\"displayName\":\"민우\",\"fetchedAt\":1790726400000}",
          "{\"displayName\":null,\"fetchedAt\":\"1790726400000\"}"
        })
    @DisplayName("JSON 아님·fetchedAt 없음·다른 판의 값은 캐시 없음으로 보고 core에서 받아 덮어쓰며, 개수만 WARN으로 남긴다")
    void refetchesAndOverwrites(String broken) {
      redis.opsForValue().set(key(HOST), broken, Duration.ofMinutes(30));

      try (CapturedLogs logs = CapturedLogs.of(CoreDisplayNameResolver.class)) {
        assertThat(resolver.resolve(Set.of(HOST))).containsEntry(HOST, core.nameOf(HOST, 1));

        assertThat(logs.warnings())
            .singleElement()
            .asString()
            .contains("count=1")
            .doesNotContain(HOST.toString());
      }
      assertThat(core.calls).containsExactly(List.of(HOST));
      assertThat(
              JSON.readTree(redis.opsForValue().get(key(HOST))).get("fetchedAt").isIntegralNumber())
          .isTrue();
      assertThat(redis.getExpire(key(HOST), TimeUnit.SECONDS)).isBetween(3590L, 3600L);
    }

    @Test
    @DisplayName("깨진 값 1명과 정상 캐시 2명이면 정상 2명은 캐시 값을 쓰고 깨진 1명만 core에 묻는다")
    void asksOnlyUnparsableUser() {
      resolver.resolve(Set.of(GUEST, LATE));
      redis.opsForValue().set(key(HOST), "{broken", Duration.ofMinutes(30));
      core.version = 2;

      Map<UUID, com.yris.cowatch.common.profile.DisplayName> names =
          resolver.resolve(Set.of(HOST, GUEST, LATE));

      assertThat(core.calls.getLast()).containsExactly(HOST);
      assertThat(names)
          .containsEntry(HOST, core.nameOf(HOST, 2))
          .containsEntry(GUEST, core.nameOf(GUEST, 1))
          .containsEntry(LATE, core.nameOf(LATE, 1));
    }

    @Test
    @DisplayName("차단 중에 깨진 값이면 core를 부르지 않고 그 사용자는 빠진다")
    void dropsUnparsableWhileOpen() {
      failCalls(1, 2, 3);
      for (int i = 0; i < 3; i++) {
        resolver.resolve(Set.of(UUID.randomUUID()));
      }
      redis.opsForValue().set(key(HOST), "{broken", Duration.ofMinutes(30));

      assertThat(resolver.resolve(Set.of(HOST))).isEmpty();
      assertThat(core.calls).hasSize(3);
    }
  }

  @Nested
  @DisplayName("예외를 던지지 않음")
  class NoThrow {

    @Test
    @DisplayName("캐시 쓰기가 실패해도 core에서 받은 닉네임은 그대로 돌려준다")
    void keepsNamesWhenCacheWriteFails() {
      StringRedisTemplate failingWrites = spy(redis);
      ValueOperations<String, String> operations = spy(redis.opsForValue());
      doReturn(operations).when(failingWrites).opsForValue();
      doThrow(new RedisSystemException("write failed", null))
          .when(operations)
          .set(anyString(), anyString(), any(Duration.class));
      CoreDisplayNameResolver withFailingWrites =
          new CoreDisplayNameResolver(
              failingWrites, new CoreProfileClient("http://core.test", core, JSON), JSON, clock);

      assertThat(withFailingWrites.resolve(Set.of(HOST, GUEST)))
          .containsEntry(HOST, core.nameOf(HOST, 1))
          .containsEntry(GUEST, core.nameOf(GUEST, 1));
    }

    @Test
    @DisplayName("캐시 읽기가 실패하면 캐시 없이 core에 묻는다")
    void asksCoreWhenCacheReadFails() {
      StringRedisTemplate failingReads = spy(redis);
      ValueOperations<String, String> operations = spy(redis.opsForValue());
      doReturn(operations).when(failingReads).opsForValue();
      doThrow(new RedisSystemException("read failed", null))
          .when(operations)
          .multiGet(anyCollection());
      CoreDisplayNameResolver withFailingReads =
          new CoreDisplayNameResolver(
              failingReads, new CoreProfileClient("http://core.test", core, JSON), JSON, clock);

      assertThat(withFailingReads.resolve(Set.of(HOST))).containsEntry(HOST, core.nameOf(HOST, 1));
    }
  }

  @Nested
  @DisplayName("이전 값")
  class PreviousValue {

    @Test
    @DisplayName("20분 전에 조회한 사용자는 core가 시간을 넘기면 이전 닉네임을 쓴다")
    void fallsBackWithinHour() {
      resolver.resolve(Set.of(HOST));
      clock.advance(Duration.ofMinutes(20));
      core.failOnCall.put(2, new HttpTimeoutException("slow"));

      assertThat(resolver.resolve(Set.of(HOST))).containsEntry(HOST, core.nameOf(HOST, 1));
      assertThat(core.calls).hasSize(2);
    }

    @Test
    @DisplayName("70분 전에 조회해 키가 만료된 사용자는 core가 시간을 넘기면 빠진다")
    void dropsExpiredEntry() {
      resolver.resolve(Set.of(HOST));
      assertThat(redis.getExpire(key(HOST), TimeUnit.SECONDS)).isBetween(3590L, 3600L);
      clock.advance(Duration.ofMinutes(70));
      redis.delete(key(HOST));
      core.failOnCall.put(2, new HttpTimeoutException("slow"));

      assertThat(resolver.resolve(Set.of(HOST))).isEmpty();
    }

    @Test
    @DisplayName("20분 전 값이 있고 core가 정상이면 한 번 물어 새 값으로 갈아쓰고 보관을 1시간으로 다시 건다")
    void refreshesStaleEntry() {
      resolver.resolve(Set.of(HOST));
      clock.advance(Duration.ofMinutes(20));
      redis.expire(key(HOST), Duration.ofMinutes(40));
      core.version = 2;

      assertThat(resolver.resolve(Set.of(HOST))).containsEntry(HOST, core.nameOf(HOST, 2));

      assertThat(core.calls).hasSize(2);
      assertThat(redis.getExpire(key(HOST), TimeUnit.SECONDS)).isBetween(3590L, 3600L);
      clock.advance(Duration.ofMinutes(5));
      assertThat(resolver.resolve(Set.of(HOST))).containsEntry(HOST, core.nameOf(HOST, 2));
      assertThat(core.calls).hasSize(2);
    }
  }

  /** 정해 둔 core 호출 차례(전송 한 번 = 한 차례)마다 시간 초과를 던진다. */
  private void failCalls(int... calls) {
    for (int call : calls) {
      core.failOnCall.put(call, new HttpTimeoutException("slow"));
    }
  }

  private static String key(UUID userId) {
    return CoreDisplayNameResolver.KEY_PREFIX + userId;
  }

  private static Set<UUID> users(int count) {
    Set<UUID> users = new LinkedHashSet<>();
    IntStream.range(0, count).forEach(i -> users.add(UUID.randomUUID()));
    return users;
  }

  private static HttpServer slowCore(AtomicLong delayMs) throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setExecutor(Executors.newCachedThreadPool());
    server.createContext(
        "/",
        exchange -> {
          try {
            Thread.sleep(delayMs.get());
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          byte[] body = "{\"items\":[]}".getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, body.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          } catch (IOException ignored) {
            // 클라이언트가 제한 시간에서 끊고 간 경우다.
          }
        });
    server.start();
    return server;
  }

  /** 가짜 core — 물은 사용자 목록을 적고, 정해 둔 호출 차례에 실패를 던진다. */
  private static final class FakeCore implements CoreProfileClient.Transport {

    private final List<List<UUID>> calls = new CopyOnWriteArrayList<>();
    private final Set<UUID> missing = new HashSet<>();
    private final Map<Integer, IOException> failOnCall = new HashMap<>();
    private int version = 1;

    @Override
    public String get(URI uri, Duration timeout) throws IOException {
      List<UUID> ids =
          Arrays.stream(uri.getQuery().substring("ids=".length()).split(","))
              .map(UUID::fromString)
              .toList();
      calls.add(ids);
      IOException failure = failOnCall.get(calls.size());
      if (failure != null) {
        throw failure;
      }
      List<Map<String, Object>> items =
          ids.stream()
              .filter(id -> !missing.contains(id))
              .map(
                  id -> {
                    com.yris.cowatch.common.profile.DisplayName name = nameOf(id, version);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("userId", id.toString());
                    item.put("nickname", name.nickname());
                    item.put("nicknameCode", name.nicknameCode());
                    return item;
                  })
              .toList();
      return JSON.writeValueAsString(Map.of("items", items));
    }

    com.yris.cowatch.common.profile.DisplayName nameOf(UUID userId, int nameVersion) {
      return new com.yris.cowatch.common.profile.DisplayName(
          userId, "닉" + nameVersion, "00000" + nameVersion);
    }
  }

  /** 테스트가 옮기는 시계. */
  private static final class MutableClock extends Clock {

    private Instant now;

    MutableClock(Instant now) {
      this.now = now;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
