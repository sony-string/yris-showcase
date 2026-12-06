package com.yris.cowatch.sync.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.catalog.OttProvider;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 동기화 스크립트 — 실제 Redis 컨테이너에 스크립트를 직접 돌려 키에 남은 것을 본다. Spring 컨텍스트를 띄우지 않는다(SPEC §4 「Lua」 층).
 *
 * <p>방 도메인의 방 상태 hash는 {@code sync-op} 케이스에서만 필요한 칸({@code status}·{@code hostId}·{@code
 * hostVersion})을 직접 적는다. 다른 스크립트는 그 키를 받지 않는다(SD-20). 시각은 Redis {@code TIME}을 멈출 수 없으므로 테스트가 읽은
 * Redis 지금을 N, 스크립트가 받아들인 지금을 M이라 하고, 경과는 {@code referenceAt}·{@code lastBroadcastAt}·예약 점수를 과거로 옮겨
 * 흉내 낸다. 표시 이름의 {@code #n}은 SPEC §4 케이스 번호다.
 */
class SyncScriptsTest {

  static final String R1 = "r_00000000000070008000000000000101";
  static final String RB = "r_0000000000007000800000000000b0b0";
  static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");
  static final UUID U2 = UUID.fromString("00000000-0000-7000-8000-000000000002");
  static final SyncOpArgs.Intervals INTERVALS =
      new SyncOpArgs.Intervals(5_000, 30_000, 2_000, 10_000, 3);
  static final long RECHECK = 60_000;

  private static LettuceConnectionFactory connectionFactory;
  static StringRedisTemplate redis;
  static SyncRedisRepository repository;

  @BeforeAll
  static void connect() {
    connectionFactory =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(
                TestcontainersConfiguration.redisHost(), TestcontainersConfiguration.redisPort()));
    connectionFactory.afterPropertiesSet();
    connectionFactory.start();
    redis = new StringRedisTemplate(connectionFactory);
    repository = new SyncRedisRepository(redis);
  }

  @AfterAll
  static void disconnect() {
    connectionFactory.destroy();
  }

  @BeforeEach
  void flush() {
    redis.getConnectionFactory().getConnection().serverCommands().flushAll();
  }

  // ---- 준비 ----

  /** 테스트가 읽은 Redis 지금(ms). */
  static long now() {
    Long time = redis.execute((RedisCallback<Long>) c -> c.serverCommands().time());
    return time;
  }

  /** A 방 상태 — 열린 방, 방장과 방장 버전. {@code sync-op}이 읽는 세 칸만 적는다. */
  static void openRoom(String roomId, UUID host, long hostVersion) {
    redis
        .opsForHash()
        .putAll(
            SyncRedisKeys.roomInfo(roomId),
            Map.of(
                "status",
                "LIVE",
                "hostId",
                host.toString(),
                "hostVersion",
                Long.toString(hostVersion)));
  }

  /** 초기화 스크립트만 — A 방 상태는 적지 않는다. */
  static SyncScriptResult init(String roomId) {
    return repository.init(
        new SyncInitArgs(
            roomId,
            17,
            4138,
            episodeJson(4127, 2, 1),
            "81004127",
            1_560_000L,
            false,
            INTERVALS.idleMs(),
            RECHECK,
            OttProvider.NETFLIX));
  }

  static String episodeJson(long id, Integer season, Integer episode) {
    return "{\"cowatchEpisodeId\":%d,\"season\":%s,\"episode\":%s}".formatted(id, season, episode);
  }

  /** R1 초기 상태 — A1 4127(시즌 2 1화) 0:00 준비중, 러닝타임 1,560초. 이어지는 보고 케이스를 위해 A 방 상태도 적는다. */
  static SyncScriptResult initR1() {
    openRoom(R1, U1, 0);
    return init(R1);
  }

  /** 지금 회차를 A1의 그 회차로 바꾼다(번호 = ID − 4126). 넷플릭스 방이라 영상은 새 칸·옛 칸 둘 다(FDH-409 §3.7). */
  static void onEpisode(String roomId, long id) {
    int number = (int) (id - 4126);
    hset(
        roomId,
        "episode",
        episodeJson(id, 2, number),
        "videoId",
        "8100" + id,
        "netflixVideoId",
        "8100" + id,
        "runtimeMs",
        "1560000",
        "final",
        id == 4138 ? "1" : "0");
  }

  static void hset(String roomId, String... fieldValues) {
    for (int i = 0; i < fieldValues.length; i += 2) {
      redis.opsForHash().put(SyncRedisKeys.state(roomId), fieldValues[i], fieldValues[i + 1]);
    }
  }

  static void hdel(String roomId, String... fields) {
    redis.opsForHash().delete(SyncRedisKeys.state(roomId), (Object[]) fields);
  }

  static Map<Object, Object> state(String roomId) {
    return redis.opsForHash().entries(SyncRedisKeys.state(roomId));
  }

  static String field(String roomId, String name) {
    Object value = redis.opsForHash().get(SyncRedisKeys.state(roomId), name);
    return value == null ? null : value.toString();
  }

  static long longField(String roomId, String name) {
    return Long.parseLong(field(roomId, name));
  }

  static Double score(String roomId, SyncTimerKind kind) {
    return redis.opsForZSet().score(SyncRedisKeys.TIMERS, kind.member(roomId));
  }

  static long silence(String roomId) {
    return score(roomId, SyncTimerKind.SILENCE).longValue();
  }

  static void schedule(String roomId, SyncTimerKind kind, long score) {
    redis.opsForZSet().add(SyncRedisKeys.TIMERS, kind.member(roomId), score);
  }

  static void status(String roomId, String status, long positionMs) {
    hset(
        roomId,
        "status",
        status,
        "positionMs",
        Long.toString(positionMs),
        "referenceAt",
        Long.toString(now() - 3_000));
  }

  /** 기본 보고 상태(SPEC §4) — 신호 있음, 마지막 보고 (0, 10), 교체 직후 횟수 없음, n = 재생 상태의 값, 마지막 방송 N − 5,000. */
  static void reportState(String roomId) {
    hset(
        roomId,
        "hostReporting",
        "1",
        "reportHostVersion",
        "0",
        "reportSeq",
        "10",
        "reportIntervalMs",
        "PLAYING".equals(field(roomId, "status")) ? "5000" : "30000",
        "lastBroadcastAt",
        Long.toString(now() - 5_000));
    hdel(roomId, "fastReportsLeft");
  }

  /** R1 4131 재생 중·기본 보고 상태. */
  static void r1Playing4131() {
    initR1();
    onEpisode(R1, 4131);
    status(R1, "PLAYING", 724_000);
    reportState(R1);
  }

  /** U1(방장 버전 0)의 R1 보고 — 회차 4131 영상. */
  static SyncScriptResult report(String cause, long seq, String status, long positionMs) {
    return report(R1, U1, 0, seq, 4131, positionMs, status, cause, null, false);
  }

  static SyncScriptResult report(
      String roomId,
      UUID reporter,
      long hostVersion,
      long seq,
      long episodeId,
      long positionMs,
      String status,
      String cause,
      String nextJson,
      boolean loaded) {
    return report(
        roomId,
        reporter,
        hostVersion,
        seq,
        episodeId,
        positionMs,
        status,
        cause,
        nextJson,
        loaded,
        OttProvider.NETFLIX);
  }

  /** 보고 OTT까지 정한 보고(FDH-409 케이스 52). */
  static SyncScriptResult report(
      String roomId,
      UUID reporter,
      long hostVersion,
      long seq,
      long episodeId,
      long positionMs,
      String status,
      String cause,
      String nextJson,
      boolean loaded,
      OttProvider provider) {
    return repository.op(
        new SyncOpArgs(
            roomId,
            "report",
            reporter.toString(),
            hostVersion,
            seq,
            episodeId,
            positionMs,
            status,
            cause,
            null,
            nextJson,
            INTERVALS,
            RECHECK,
            loaded,
            provider));
  }

  /** 넷플릭스 방 다음 회차 JSON — 새 칸 {@code videoId}와 옛 칸 {@code netflixVideoId}가 같은 값(FDH-409 §3.7). */
  static String nextJson(long id) {
    return ("{\"type\":\"NEXT\",\"episode\":%s,\"videoId\":\"8100%d\",\"netflixVideoId\":\"8100%d\","
            + "\"runtimeMs\":1560000,\"final\":%s}")
        .formatted(episodeJson(id, 2, (int) (id - 4126)), id, id, id == 4138);
  }

  static SyncScriptResult silenceOp(String roomId) {
    Double score = score(roomId, SyncTimerKind.SILENCE);
    return silenceOp(roomId, score == null ? "0" : String.format("%.0f", score));
  }

  static SyncScriptResult silenceOp(String roomId, String readScore) {
    return repository.op(
        new SyncOpArgs(
            roomId, "silence", null, null, null, null, null, null, null, readScore, null, INTERVALS,
            RECHECK, false, null));
  }

  static SyncScriptResult hostChanged(String roomId, long hostVersion) {
    return hostChanged(roomId, hostVersion, false);
  }

  static SyncScriptResult hostChanged(String roomId, long hostVersion, boolean loaded) {
    return repository.op(
        new SyncOpArgs(
            roomId,
            "host-changed",
            null,
            hostVersion,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            INTERVALS,
            RECHECK,
            loaded,
            null));
  }

  static Set<String> keys() {
    return redis.keys("*");
  }

  // ---- 케이스 ----

  @Nested
  @DisplayName("초기화(sync-init)")
  class Init {

    @Test
    @DisplayName("#3 같은 방을 두 번 초기화하면 둘째는 EXISTS이고 버전·침묵 예약이 그대로다")
    void secondInitKeepsState() {
      SyncScriptResult first = init(R1);
      Double silence = score(R1, SyncTimerKind.SILENCE);

      SyncScriptResult second = init(R1);

      assertThat(first.code()).isEqualTo(SyncScriptCode.CREATED);
      assertThat(second.code()).isEqualTo(SyncScriptCode.EXISTS);
      assertThat(field(R1, "syncVersion")).isEqualTo(Long.toString(first.nowMs()));
      assertThat(score(R1, SyncTimerKind.SILENCE)).isEqualTo(silence);
    }

    @Test
    @DisplayName(
        "#1 칸 — 시작 회차 0:00 준비중, syncVersion = changeVersion = M, n 30000, hostReporting 0, 보고 칸 없음, 침묵 = M + 60,000")
    void initialFields() {
      SyncScriptResult result = init(R1);
      long m = result.nowMs();

      assertThat(state(R1))
          .containsOnlyKeys(
              "cowatchTitleId",
              "endCowatchEpisodeId",
              "episode",
              "final",
              "status",
              "positionMs",
              "referenceAt",
              "completed",
              "syncVersion",
              "changeVersion",
              "reportIntervalMs",
              "hostReporting",
              "provider",
              "videoId",
              "netflixVideoId",
              "runtimeMs")
          .containsEntry("status", "PREPARING")
          .containsEntry("positionMs", "0")
          .containsEntry("completed", "0")
          .containsEntry("final", "0")
          .containsEntry("runtimeMs", "1560000")
          .containsEntry("netflixVideoId", "81004127")
          .containsEntry("reportIntervalMs", "30000")
          .containsEntry("hostReporting", "0")
          .containsEntry("syncVersion", Long.toString(m))
          .containsEntry("changeVersion", Long.toString(m));
      assertThat(redis.opsForZSet().range(SyncRedisKeys.TIMERS, 0, -1))
          .containsExactly(SyncTimerKind.SILENCE.member(R1));
      assertThat(silence(R1)).isEqualTo(m + 60_000);
    }

    @Test
    @DisplayName("#6 유실 뒤 다시 만든 상태의 버전은 지금이라 잃기 전 버전보다 크다")
    void versionAfterLossIsLarger() {
      long before = now() - 600_000;

      SyncScriptResult result = init(R1);

      assertThat(longField(R1, "syncVersion")).isEqualTo(result.nowMs()).isGreaterThan(before);
    }

    @Test
    @DisplayName("초기화는 A 방 상태를 읽지 않는다 — A 키가 없어도 만들고 A 키를 만들지 않는다(SD-20)")
    void ignoresRoomInfo() {
      SyncScriptResult result =
          repository.init(
              new SyncInitArgs(
                  R1,
                  17,
                  4138,
                  episodeJson(4127, 2, 1),
                  null,
                  null,
                  true,
                  30_000,
                  RECHECK,
                  OttProvider.NETFLIX));

      assertThat(result.code()).isEqualTo(SyncScriptCode.CREATED);
      assertThat(keys()).containsExactlyInAnyOrder(SyncRedisKeys.state(R1), SyncRedisKeys.TIMERS);
      assertThat(state(R1))
          .containsEntry("final", "1")
          .doesNotContainKeys("netflixVideoId", "runtimeMs");
    }
  }

  @Nested
  @DisplayName("읽기(sync-read)")
  class Read {

    @Test
    @DisplayName("#15 상태 없음 NO_STATE·키 수 그대로 / 있음 OK·상태 / 있음·A 상태 없음도 OK·상태(A 키를 읽지 않음)")
    void readsOnly() {
      openRoom(R1, U1, 3);
      Set<String> before = keys();

      SyncReadResult none = repository.read(R1);

      assertThat(none.code()).isEqualTo(SyncScriptCode.NO_STATE);
      assertThat(none.state()).isEmpty();
      assertThat(keys()).isEqualTo(before);

      init(R1);
      SyncReadResult found = repository.read(R1);
      assertThat(found.code()).isEqualTo(SyncScriptCode.OK);
      assertThat(found.state()).containsEntry("status", "PREPARING");
      assertThat(found.nowMs()).isCloseTo(now(), within(1_000L));

      redis.delete(SyncRedisKeys.roomInfo(R1));
      Set<String> withoutInfo = keys();
      SyncReadResult withoutRoom = repository.read(R1);
      assertThat(withoutRoom.code()).isEqualTo(SyncScriptCode.OK);
      assertThat(withoutRoom.state()).isEqualTo(found.state());
      assertThat(keys()).isEqualTo(withoutInfo);
    }
  }

  @Nested
  @DisplayName("보고 판정(sync-op report)")
  class Reports {

    @Test
    @DisplayName(
        "#23 이동 — 멈춤·재생 중 모두 seek(seq 11, 870,000)이면 위치 870,000·재생 상태 그대로·changeVersion 오름·원인 seek")
    void seek() {
      for (String status : List.of("PAUSED", "PLAYING")) {
        r1Playing4131();
        status(R1, status, 100_000);
        long change = longField(R1, "changeVersion");

        SyncScriptResult result = report("seek", 11, status, 870_000);

        assertThat(result.code()).isEqualTo(SyncScriptCode.OK);
        assertThat(result.detail()).isEqualTo("seek");
        assertThat(state(R1))
            .containsEntry("positionMs", "870000")
            .containsEntry("status", status)
            .containsEntry("lastCause", "seek");
        assertThat(longField(R1, "changeVersion"))
            .isGreaterThan(change)
            .isEqualTo(longField(R1, "syncVersion"));
        flush();
      }
    }

    @Test
    @DisplayName(
        "#29 교체 직후 — A가 U2·버전 1이면 U1·U2의 hv 0 tick은 not-host, U2 tick(hv 1, seq 1)은 받아 (1, 1)")
    void formerHost() {
      r1Playing4131();
      hset(R1, "reportSeq", "412");
      openRoom(R1, U2, 1);
      Map<Object, Object> before = state(R1);

      SyncScriptResult oldHost = report(R1, U1, 0, 413, 4131, 10, "PLAYING", "tick", null, false);
      SyncScriptResult staleVersion =
          report(R1, U2, 0, 413, 4131, 10, "PLAYING", "tick", null, false);

      assertThat(oldHost.code()).isEqualTo(SyncScriptCode.DROPPED);
      assertThat(oldHost.detail()).isEqualTo("not-host");
      assertThat(staleVersion.code()).isEqualTo(SyncScriptCode.DROPPED);
      assertThat(staleVersion.detail()).isEqualTo("not-host");
      assertThat(state(R1)).isEqualTo(before);

      SyncScriptResult newHost = report(R1, U2, 1, 1, 4131, 10, "PLAYING", "tick", null, false);

      assertThat(newHost.code()).isIn(SyncScriptCode.OK, SyncScriptCode.STORED);
      assertThat(state(R1)).containsEntry("reportHostVersion", "1").containsEntry("reportSeq", "1");
    }

    @Test
    @DisplayName("#32 순번 역행 — seq 11·12를 받아들인 뒤 seek(seq 11)은 stale, 상태는 seq 12의 것")
    void staleSeq() {
      r1Playing4131();
      report("pause", 11, "PAUSED", 724_000);
      report("seek", 12, "PAUSED", 800_000);
      Map<Object, Object> before = state(R1);

      SyncScriptResult result = report("seek", 11, "PAUSED", 870_000);

      assertThat(result.code()).isEqualTo(SyncScriptCode.DROPPED);
      assertThat(result.detail()).isEqualTo("stale");
      assertThat(result.state()).isEmpty();
      assertThat(state(R1)).isEqualTo(before).containsEntry("positionMs", "800000");
    }

    @Test
    @DisplayName("#33 완료 뒤 — 모든 원인의 보고는 DROPPED completed, 상태·버전·예약 그대로")
    void afterCompleted() {
      r1Playing4131();
      hset(R1, "completed", "1");
      Map<Object, Object> before = state(R1);
      long silence = silence(R1);

      int seq = 11;
      for (String cause :
          List.of("tick", "play", "pause", "seek", "buffer", "ad", "episode", "newhost")) {
        SyncScriptResult result =
            report(R1, U1, 0, seq++, 4131, 10, "PLAYING", cause, nextJson(4132), false);
        assertThat(result.code()).as(cause).isEqualTo(SyncScriptCode.DROPPED);
        assertThat(result.detail()).as(cause).isEqualTo("completed");
      }

      assertThat(state(R1)).isEqualTo(before);
      assertThat(silence(R1)).isEqualTo(silence);
    }

    @Test
    @DisplayName("#62 회차 바뀜은 위치와 무관 — 4131 PAUSED 100에서 episode(81004132)를 받아들인다")
    void episodeRegardlessOfPosition() {
      r1Playing4131();
      status(R1, "PAUSED", 100);

      SyncScriptResult result =
          report(R1, U1, 0, 11, 4131, 3_000, "PLAYING", "episode", nextJson(4132), false);

      assertThat(result.code()).isEqualTo(SyncScriptCode.EPISODE);
      assertThat(result.detail()).isEqualTo("episode");
      assertThat(state(R1))
          .containsEntry("episode", episodeJson(4132, 2, 6))
          .containsEntry("netflixVideoId", "81004132")
          .containsEntry("final", "0")
          .containsEntry("status", "PLAYING")
          .containsEntry("positionMs", "3000");
    }

    @Test
    @DisplayName("#63 지난 회차 — 4132에서 episode(cowatchEpisodeId 4131, 81004132)는 episode-mismatch")
    void pastEpisode() {
      r1Playing4131();
      onEpisode(R1, 4132);
      Map<Object, Object> before = state(R1);

      SyncScriptResult result =
          report(R1, U1, 0, 11, 4131, 3_000, "PLAYING", "episode", nextJson(4132), false);

      assertThat(result.code()).isEqualTo(SyncScriptCode.DROPPED);
      assertThat(result.detail()).isEqualTo("episode-mismatch");
      assertThat(state(R1)).isEqualTo(before);
    }

    @Test
    @DisplayName(
        "#123 하한 — 마지막 방송 N − 1,000이면 tick은 STORED, 위치·순번·버전 바뀜, 마지막 방송 그대로, 침묵 M + 15,000")
    void storedOnly() {
      r1Playing4131();
      String last = Long.toString(now() - 1_000);
      hset(R1, "lastBroadcastAt", last);
      long version = longField(R1, "syncVersion");

      SyncScriptResult result = report("tick", 11, "PLAYING", 750_000);

      assertThat(result.code()).isEqualTo(SyncScriptCode.STORED);
      assertThat(result.detail()).isNull();
      assertThat(result.state()).isEmpty();
      long m = result.nowMs();
      assertThat(state(R1))
          .containsEntry("positionMs", "750000")
          .containsEntry("referenceAt", Long.toString(m))
          .containsEntry("reportSeq", "11")
          .containsEntry("lastBroadcastAt", last);
      assertThat(longField(R1, "syncVersion")).isGreaterThan(version);
      assertThat(silence(R1)).isEqualTo(m + 15_000);
    }

    @Test
    @DisplayName(
        "#125 바뀜 보고는 늘 방송 — 마지막 방송 N − 500이어도 pause·seek·buffer·ad·newhost 각각 OK, changeVersion 오름")
    void changesAlwaysBroadcast() {
      for (String cause : List.of("pause", "seek", "buffer", "ad", "newhost")) {
        r1Playing4131();
        hset(R1, "lastBroadcastAt", Long.toString(now() - 500));
        long change = longField(R1, "changeVersion");
        String status =
            switch (cause) {
              case "pause" -> "PAUSED";
              case "buffer" -> "BUFFERING";
              case "ad" -> "AD";
              default -> "PLAYING";
            };

        SyncScriptResult result = report(cause, 11, status, 724_000);

        assertThat(result.code()).as(cause).isEqualTo(SyncScriptCode.OK);
        assertThat(result.detail()).as(cause).isEqualTo(cause);
        assertThat(longField(R1, "changeVersion")).as(cause).isGreaterThan(change);
        flush();
      }
    }

    @Test
    @DisplayName(
        "#126 신호 없음 뒤 첫 주기 보고 — hostReporting 0·마지막 방송 N − 500이어도 tick은 OK, hostReporting 1, 원인 tick")
    void firstTickAfterSilence() {
      r1Playing4131();
      hset(R1, "hostReporting", "0", "lastBroadcastAt", Long.toString(now() - 500));

      SyncScriptResult result = report("tick", 11, "PLAYING", 727_000);

      assertThat(result.code()).isEqualTo(SyncScriptCode.OK);
      assertThat(result.detail()).isEqualTo("tick");
      assertThat(field(R1, "hostReporting")).isEqualTo("1");
    }

    @Test
    @DisplayName(
        "#128 newhost는 순번 무관 — reportSeq 412에서 newhost(seq 1)를 받아 순번 1·횟수 3·n 2000, 이어 tick(seq 2)도 받는다")
    void newhostResetsSeq() {
      r1Playing4131();
      hset(R1, "reportSeq", "412", "hostReporting", "0");
      long change = longField(R1, "changeVersion");

      SyncScriptResult result = report("newhost", 1, "PAUSED", 724_000);

      assertThat(result.code()).isEqualTo(SyncScriptCode.OK);
      assertThat(result.detail()).isEqualTo("newhost");
      assertThat(state(R1))
          .containsEntry("reportSeq", "1")
          .containsEntry("fastReportsLeft", "3")
          .containsEntry("reportIntervalMs", "2000")
          .containsEntry("hostReporting", "1")
          .containsEntry("status", "PAUSED");
      assertThat(longField(R1, "changeVersion")).isGreaterThan(change);

      SyncScriptResult next = report("tick", 2, "PAUSED", 724_000);

      assertThat(next.code()).isIn(SyncScriptCode.OK, SyncScriptCode.STORED);
      assertThat(field(R1, "reportSeq")).isEqualTo("2");
    }

    @Test
    @DisplayName("#130 보고마다 침묵 미룸 — 재생 중 n 5000이면 방송한 tick·저장만 한 tick 모두 침묵 = M + 15,000")
    void silencePostponedByEveryReport() {
      r1Playing4131();

      SyncScriptResult broadcast = report("tick", 11, "PLAYING", 727_000);

      assertThat(broadcast.code()).isEqualTo(SyncScriptCode.OK);
      assertThat(silence(R1)).isEqualTo(broadcast.nowMs() + 15_000);

      SyncScriptResult stored = report("tick", 12, "PLAYING", 728_000);

      assertThat(stored.code()).isEqualTo(SyncScriptCode.STORED);
      assertThat(silence(R1)).isEqualTo(stored.nowMs() + 15_000);
    }

    @Test
    @DisplayName(
        "#131 n 바꾼 직후 — pause는 n 30000·침묵 M + 90,000 → tick M + 90,000 → play는 n 5000·M + 90,000 → tick M + 15,000")
    void silenceAfterIntervalChange() {
      r1Playing4131();

      SyncScriptResult pause = report("pause", 11, "PAUSED", 724_000);
      assertThat(field(R1, "reportIntervalMs")).isEqualTo("30000");
      assertThat(silence(R1)).isEqualTo(pause.nowMs() + 90_000);

      SyncScriptResult tick = report("tick", 12, "PAUSED", 724_000);
      assertThat(silence(R1)).isEqualTo(tick.nowMs() + 90_000);

      SyncScriptResult play = report("play", 13, "PLAYING", 724_000);
      assertThat(field(R1, "reportIntervalMs")).isEqualTo("5000");
      assertThat(silence(R1)).isEqualTo(play.nowMs() + 90_000);

      SyncScriptResult again = report("tick", 14, "PLAYING", 725_000);
      assertThat(silence(R1)).isEqualTo(again.nowMs() + 15_000);
    }

    @Test
    @DisplayName(
        "#134 n 재생 상태별 — 횟수·부하 없음이면 PLAYING 5000 / PAUSED·BUFFERING·AD·ENDED 30000 / 준비중 방의 PAUSED 보고 30000")
    void intervalByStatus() {
      Map<String, String> expected =
          Map.of(
              "PLAYING", "5000",
              "PAUSED", "30000",
              "BUFFERING", "30000",
              "AD", "30000",
              "ENDED", "30000");
      for (Map.Entry<String, String> entry : expected.entrySet()) {
        r1Playing4131();

        report("seek", 11, entry.getKey(), 724_000);

        assertThat(field(R1, "reportIntervalMs")).as(entry.getKey()).isEqualTo(entry.getValue());
        flush();
      }
      initR1();
      reportState(R1);
      report(R1, U1, 0, 11, 4127, 0, "PAUSED", "newhost", null, false);
      hdel(R1, "fastReportsLeft");
      report(R1, U1, 0, 12, 4127, 0, "PAUSED", "tick", null, false);
      assertThat(field(R1, "status")).isEqualTo("PREPARING");
      assertThat(field(R1, "reportIntervalMs")).isEqualTo("30000");
    }

    @Test
    @DisplayName(
        "#135 교체 직후 — newhost(seq 1) 뒤 PLAYING tick 셋이면 n 2000(3) → 2000(2) → 2000(1) → 5000(0), 셋째 tick 원인 interval")
    void fastReports() {
      r1Playing4131();

      report("newhost", 1, "PLAYING", 724_000);
      assertThat(state(R1))
          .containsEntry("reportIntervalMs", "2000")
          .containsEntry("fastReportsLeft", "3");

      SyncScriptResult last = null;
      for (int seq = 2; seq <= 4; seq++) {
        hset(R1, "lastBroadcastAt", Long.toString(now() - 2_000));
        last = report("tick", seq, "PLAYING", 724_000 + seq * 2_000L);
        if (seq < 4) {
          assertThat(field(R1, "reportIntervalMs")).isEqualTo("2000");
          assertThat(field(R1, "fastReportsLeft")).isEqualTo(Integer.toString(4 - seq));
        }
      }

      assertThat(field(R1, "reportIntervalMs")).isEqualTo("5000");
      assertThat(state(R1)).doesNotContainKey("fastReportsLeft");
      assertThat(last.code()).isEqualTo(SyncScriptCode.OK);
      assertThat(last.detail()).isEqualTo("interval");
    }

    @Test
    @DisplayName(
        "#141 준비중 유지 — newhost·seek·pause의 PAUSED·BUFFERING·AD·ENDED는 PREPARING 그대로·위치만 보고 값, play(PLAYING)면 PLAYING")
    void preparingKept() {
      initR1();
      reportState(R1);
      int seq = 11;
      for (String cause : List.of("newhost", "seek", "pause")) {
        for (String status : List.of("PAUSED", "BUFFERING", "AD", "ENDED")) {
          long position = seq * 1_000L;
          SyncScriptResult result =
              report(R1, U1, 0, seq++, 4127, position, status, cause, null, false);

          assertThat(result.code()).as(cause + "/" + status).isEqualTo(SyncScriptCode.OK);
          assertThat(state(R1))
              .as(cause + "/" + status)
              .containsEntry("status", "PREPARING")
              .containsEntry("positionMs", Long.toString(position))
              .containsEntry("completed", "0");
        }
      }

      report(R1, U1, 0, seq, 4127, 0, "PLAYING", "play", null, false);

      assertThat(field(R1, "status")).isEqualTo("PLAYING");
    }

    @Test
    @DisplayName(
        "#142 종료 회차 아닌 끝 — 4131(final 0)에서 pause(ENDED, 1,500,000)면 PAUSED, completed 0, OK")
    void endedOnNonFinal() {
      r1Playing4131();

      SyncScriptResult result = report("pause", 11, "ENDED", 1_500_000);

      assertThat(result.code()).isEqualTo(SyncScriptCode.OK);
      assertThat(state(R1))
          .containsEntry("status", "PAUSED")
          .containsEntry("completed", "0")
          .containsEntry("positionMs", "1500000");
    }

    @Test
    @DisplayName("#143 다른 회차 보고 — 4131 방에 회차 4133인 tick·pause·newhost는 episode-mismatch, 상태 그대로")
    void otherEpisode() {
      r1Playing4131();
      Map<Object, Object> before = state(R1);

      int seq = 11;
      for (String cause : List.of("tick", "pause", "newhost")) {
        SyncScriptResult result = report(R1, U1, 0, seq++, 4133, 10, "PAUSED", cause, null, false);

        assertThat(result.code()).as(cause).isEqualTo(SyncScriptCode.DROPPED);
        assertThat(result.detail()).as(cause).isEqualTo("episode-mismatch");
      }
      assertThat(state(R1)).isEqualTo(before);
    }

    @Test
    @DisplayName("부하 단계면 재생 중 tick의 n은 10000이고 바뀌었으니 원인 interval, 멈춘 방은 30000 그대로(LD-13)")
    void loadStage() {
      r1Playing4131();

      SyncScriptResult result = report(R1, U1, 0, 11, 4131, 727_000, "PLAYING", "tick", null, true);

      assertThat(result.detail()).isEqualTo("interval");
      assertThat(field(R1, "reportIntervalMs")).isEqualTo("10000");

      report(R1, U1, 0, 12, 4131, 727_000, "PAUSED", "pause", null, true);
      assertThat(field(R1, "reportIntervalMs")).isEqualTo("30000");
    }

    @Test
    @DisplayName("종료 회차 — 위치가 러닝타임 이상이면 COMPLETED·PAUSED·보고 위치, 러닝타임 없으면 ENDED 보고로만 완료")
    void finalEpisodeCompletes() {
      r1Playing4131();
      onEpisode(R1, 4138);

      SyncScriptResult early =
          report(R1, U1, 0, 11, 4138, 1_559_999, "PLAYING", "tick", null, false);
      assertThat(early.code()).isNotEqualTo(SyncScriptCode.COMPLETED);

      SyncScriptResult result =
          report(R1, U1, 0, 12, 4138, 1_560_000, "PLAYING", "tick", null, false);

      assertThat(result.code()).isEqualTo(SyncScriptCode.COMPLETED);
      assertThat(result.detail()).isEqualTo("tick");
      assertThat(state(R1))
          .containsEntry("completed", "1")
          .containsEntry("status", "PAUSED")
          .containsEntry("positionMs", "1560000");

      flush();
      r1Playing4131();
      onEpisode(R1, 4138);
      hdel(R1, "runtimeMs");
      assertThat(report(R1, U1, 0, 11, 4138, 9_000_000, "PLAYING", "tick", null, false).code())
          .isNotEqualTo(SyncScriptCode.COMPLETED);
      assertThat(report(R1, U1, 0, 12, 4138, 9_000_000, "ENDED", "pause", null, false).code())
          .isEqualTo(SyncScriptCode.COMPLETED);
    }

    @Test
    @DisplayName("다음 회차의 번호·링크·러닝타임이 null이면 칸을 지우고 final을 따른다")
    void nextEpisodeWithNulls() {
      r1Playing4131();
      String next =
          "{\"type\":\"NEXT\",\"episode\":{\"cowatchEpisodeId\":4132,\"season\":null,\"episode\":null},"
              + "\"netflixVideoId\":null,\"runtimeMs\":null,\"final\":true}";

      SyncScriptResult result = report(R1, U1, 0, 11, 4131, 0, "PAUSED", "episode", next, false);

      assertThat(result.code()).isEqualTo(SyncScriptCode.EPISODE);
      assertThat(state(R1))
          .containsEntry("episode", episodeJson(4132, null, null))
          .containsEntry("final", "1")
          .doesNotContainKeys("netflixVideoId", "runtimeMs");
    }

    @Test
    @DisplayName("배포 전 모양의 칸 다섯은 보고를 받아들일 때 지운다(LD-15)")
    void legacyFieldsRemoved() {
      r1Playing4131();
      hset(
          R1,
          "autoPlayArmed",
          "1",
          "autoPlayAt",
          "1",
          "hostVideoId",
          "81004131",
          "hostVideoHostVersion",
          "0",
          "lastRequestId",
          "pLay0001");

      report("newhost", 1, "PLAYING", 724_000);

      assertThat(state(R1))
          .doesNotContainKeys(
              "autoPlayArmed",
              "autoPlayAt",
              "hostVideoId",
              "hostVideoHostVersion",
              "lastRequestId");
    }

    @Test
    @DisplayName("버전은 지금이고, 이전 버전 이하이면 이전 + 1이다(LD-10)")
    void versionRule() {
      r1Playing4131();
      long future = now() + 600_000;
      hset(R1, "syncVersion", Long.toString(future));

      report("pause", 11, "PAUSED", 724_000);

      assertThat(longField(R1, "syncVersion")).isEqualTo(future + 1);
      assertThat(longField(R1, "changeVersion")).isEqualTo(future + 1);
    }
  }

  @Nested
  @DisplayName("방장 교체(sync-op host-changed)")
  class HostChanges {

    @Test
    @DisplayName("#56 교체 — 신호 0·보고 버전 1·순번 없음·횟수 3·n 2000, 위치·changeVersion 그대로, 침묵 M + 60,000")
    void hostChanged() {
      r1Playing4131();
      hset(R1, "reportSeq", "412");
      openRoom(R1, U2, 1);
      Map<Object, Object> before = state(R1);

      SyncScriptResult result = SyncScriptsTest.hostChanged(R1, 1);

      assertThat(result.code()).isEqualTo(SyncScriptCode.OK);
      assertThat(result.detail()).isEqualTo("host-changed");
      long m = result.nowMs();
      assertThat(state(R1))
          .containsEntry("hostReporting", "0")
          .containsEntry("reportHostVersion", "1")
          .containsEntry("fastReportsLeft", "3")
          .containsEntry("reportIntervalMs", "2000")
          .containsEntry("lastBroadcastAt", Long.toString(m))
          .containsEntry("positionMs", before.get("positionMs"))
          .containsEntry("referenceAt", before.get("referenceAt"))
          .containsEntry("changeVersion", before.get("changeVersion"))
          .doesNotContainKey("reportSeq");
      assertThat(silence(R1)).isEqualTo(m + 60_000);
    }

    @Test
    @DisplayName(
        "#57 같은 사건 두 번 — 교체 뒤 U2 newhost(hv 1, seq 1)를 받아들이고 같은 사건이 다시 오면 UNCHANGED, hostReporting 1·reportSeq 1 그대로")
    void sameEventTwice() {
      r1Playing4131();
      openRoom(R1, U2, 1);
      SyncScriptsTest.hostChanged(R1, 1);
      report(R1, U2, 1, 1, 4131, 724_000, "PLAYING", "newhost", null, false);
      Map<Object, Object> before = state(R1);

      SyncScriptResult again = SyncScriptsTest.hostChanged(R1, 1);

      assertThat(again.code()).isEqualTo(SyncScriptCode.UNCHANGED);
      assertThat(state(R1))
          .isEqualTo(before)
          .containsEntry("hostReporting", "1")
          .containsEntry("reportSeq", "1");
    }

    @Test
    @DisplayName("#58 낡은 사건 — A 버전 2에 사건 1은 UNCHANGED")
    void staleEvent() {
      r1Playing4131();
      openRoom(R1, U2, 2);
      Map<Object, Object> before = state(R1);

      assertThat(SyncScriptsTest.hostChanged(R1, 1).code()).isEqualTo(SyncScriptCode.UNCHANGED);
      assertThat(state(R1)).isEqualTo(before);
    }

    @Test
    @DisplayName(
        "#59 신호 없음 중 교체 — PAUSED·hostReporting 0·A 버전 1에 사건 1이면 OK, reportHostVersion 1, 원인 host-changed")
    void hostChangedDuringSilence() {
      r1Playing4131();
      status(R1, "PAUSED", 724_000);
      hset(R1, "hostReporting", "0");
      openRoom(R1, U2, 1);

      SyncScriptResult result = SyncScriptsTest.hostChanged(R1, 1);

      assertThat(result.code()).isEqualTo(SyncScriptCode.OK);
      assertThat(result.detail()).isEqualTo("host-changed");
      assertThat(field(R1, "reportHostVersion")).isEqualTo("1");
    }

    @Test
    @DisplayName("부하 단계의 교체는 n 10000(교체 직후 2초보다 하한이 크다)")
    void hostChangedUnderLoad() {
      r1Playing4131();
      openRoom(R1, U2, 1);

      SyncScriptsTest.hostChanged(R1, 1, true);

      assertThat(field(R1, "reportIntervalMs")).isEqualTo("10000");
    }
  }

  @Nested
  @DisplayName("침묵(sync-op silence)")
  class Silences {

    @Test
    @DisplayName(
        "침묵 마감 — hostReporting 1이면 0·버전 오름·원인 silence·침묵 = M + 60,000, 다시 오면 SKIPPED·예약만 다시")
    void silenceFires() {
      r1Playing4131();
      schedule(R1, SyncTimerKind.SILENCE, now() - 10);
      long version = longField(R1, "syncVersion");

      SyncScriptResult result = silenceOp(R1);

      assertThat(result.code()).isEqualTo(SyncScriptCode.OK);
      assertThat(result.detail()).isEqualTo("silence");
      assertThat(field(R1, "hostReporting")).isEqualTo("0");
      assertThat(longField(R1, "syncVersion")).isGreaterThan(version);
      assertThat(silence(R1)).isEqualTo(result.nowMs() + 60_000);

      Map<Object, Object> after = state(R1);
      schedule(R1, SyncTimerKind.SILENCE, now() - 10);
      SyncScriptResult again = silenceOp(R1);

      assertThat(again.code()).isEqualTo(SyncScriptCode.SKIPPED);
      assertThat(state(R1)).isEqualTo(after);
      assertThat(silence(R1)).isEqualTo(again.nowMs() + 60_000);
    }

    @Test
    @DisplayName("#55 점수 바뀜 — 읽은 점수 S 뒤 보고가 점수를 옮기면 침묵(S)은 GONE, 상태 그대로")
    void scoreMoved() {
      r1Playing4131();
      long read = now() - 10;
      schedule(R1, SyncTimerKind.SILENCE, read);
      report("tick", 11, "PLAYING", 727_000);
      Map<Object, Object> before = state(R1);

      SyncScriptResult result = silenceOp(R1, Long.toString(read));

      assertThat(result.code()).isEqualTo(SyncScriptCode.GONE);
      assertThat(state(R1)).isEqualTo(before);
    }

    @Test
    @DisplayName(
        "#133 완료 방 — completed 1·hostReporting 1에 마감이 지나면 SKIPPED, 상태 그대로, 침묵 = M + 60,000")
    void completedRoom() {
      r1Playing4131();
      hset(R1, "completed", "1");
      schedule(R1, SyncTimerKind.SILENCE, now() - 10);
      Map<Object, Object> before = state(R1);

      SyncScriptResult result = silenceOp(R1);

      assertThat(result.code()).isEqualTo(SyncScriptCode.SKIPPED);
      assertThat(state(R1)).isEqualTo(before);
      assertThat(silence(R1)).isEqualTo(result.nowMs() + 60_000);
    }

    @Test
    @DisplayName("A 상태 없음 RESTORE_NEEDED, LIVE 아님 ROOM_ENDED, 상태 없음 NO_STATE(침묵은 원소 삭제)")
    void statusCodes() {
      schedule(R1, SyncTimerKind.SILENCE, now() - 10);
      assertThat(silenceOp(R1).code()).isEqualTo(SyncScriptCode.RESTORE_NEEDED);
      assertThat(report("tick", 11, "PLAYING", 0).code()).isEqualTo(SyncScriptCode.RESTORE_NEEDED);

      openRoom(R1, U1, 0);
      assertThat(silenceOp(R1).code()).isEqualTo(SyncScriptCode.NO_STATE);
      assertThat(score(R1, SyncTimerKind.SILENCE)).isNull();
      assertThat(report("tick", 11, "PLAYING", 0).code()).isEqualTo(SyncScriptCode.NO_STATE);
      assertThat(SyncScriptsTest.hostChanged(R1, 0).code()).isEqualTo(SyncScriptCode.NO_STATE);

      redis.opsForHash().put(SyncRedisKeys.roomInfo(R1), "status", "ENDED");
      assertThat(report("tick", 11, "PLAYING", 0).code()).isEqualTo(SyncScriptCode.ROOM_ENDED);
    }

    @Test
    @DisplayName("침묵 원소가 없거나 점수가 다르면 GONE")
    void gone() {
      initR1();

      assertThat(silenceOp(R1, "1").code()).isEqualTo(SyncScriptCode.GONE);
    }
  }

  @Nested
  @DisplayName("예약 꺼내기·미루기·정리")
  class Timers {

    @Test
    @DisplayName(
        "때가 된 침묵을 점수 순으로 꺼내고 지우지 않는다. 그 안의 옛 멤버(resend·autoplay·runtime)는 지우고 수만 돌려준다(LD-15)")
    void due() {
      long n = now();
      schedule(R1, SyncTimerKind.SILENCE, n - 30);
      redis.opsForZSet().add(SyncRedisKeys.TIMERS, R1 + ":resend", n - 25);
      redis.opsForZSet().add(SyncRedisKeys.TIMERS, RB + ":autoplay", n - 20);
      schedule(RB, SyncTimerKind.SILENCE, n - 10);
      redis.opsForZSet().add(SyncRedisKeys.TIMERS, RB + ":runtime", n + 60_000);

      DueTimers due = repository.due(100, RECHECK);

      assertThat(due.timers())
          .containsExactly(
              new DueTimer(R1, SyncTimerKind.SILENCE, Long.toString(n - 30)),
              new DueTimer(RB, SyncTimerKind.SILENCE, Long.toString(n - 10)));
      assertThat(due.legacyRemoved()).isEqualTo(2);
      assertThat(redis.opsForZSet().range(SyncRedisKeys.TIMERS, 0, -1))
          .containsExactlyInAnyOrder(
              SyncTimerKind.SILENCE.member(R1), SyncTimerKind.SILENCE.member(RB), RB + ":runtime");
    }

    @Test
    @DisplayName(
        "(리뷰 회귀) 옛 멤버를 지운 방에 침묵 예약이 없으면 지금 + 다시 잡는 간격으로 넣고(NX), 있으면 그대로 둔다 — 끝난 방 정리 예약이 0개가 되지 않게")
    void dueSchedulesSilenceForLegacyOnlyRoom() {
      long n = now();
      redis.opsForZSet().add(SyncRedisKeys.TIMERS, R1 + ":resend", n - 25);
      schedule(RB, SyncTimerKind.SILENCE, n + 5_000);
      redis.opsForZSet().add(SyncRedisKeys.TIMERS, RB + ":autoplay", n - 20);

      DueTimers due = repository.due(100, RECHECK);

      assertThat(due.timers()).isEmpty();
      assertThat(due.legacyRemoved()).isEqualTo(2);
      assertThat(redis.opsForZSet().range(SyncRedisKeys.TIMERS, 0, -1))
          .containsExactlyInAnyOrder(
              SyncTimerKind.SILENCE.member(R1), SyncTimerKind.SILENCE.member(RB));
      assertThat(score(R1, SyncTimerKind.SILENCE)).isEqualTo(due.nowMs() + (double) RECHECK);
      assertThat(score(RB, SyncTimerKind.SILENCE)).isEqualTo(n + 5_000.0);
    }

    @Test
    @DisplayName("때가 된 원소는 개수만큼만 본다")
    void dueBatch() {
      long n = now();
      schedule(R1, SyncTimerKind.SILENCE, n - 30);
      schedule(RB, SyncTimerKind.SILENCE, n - 20);

      assertThat(repository.due(1, RECHECK).timers())
          .containsExactly(new DueTimer(R1, SyncTimerKind.SILENCE, Long.toString(n - 30)));
    }

    @Test
    @DisplayName("미루기는 읽은 점수 그대로일 때만 지금 + 지연으로 옮긴다")
    void postpone() {
      long n = now();
      schedule(R1, SyncTimerKind.SILENCE, n - 10);
      DueTimer read = new DueTimer(R1, SyncTimerKind.SILENCE, Long.toString(n - 10));

      boolean moved = repository.postpone(read, 5_000);
      boolean again = repository.postpone(read, 5_000);

      assertThat(moved).isTrue();
      assertThat(again).isFalse();
      assertThat(score(R1, SyncTimerKind.SILENCE)).isCloseTo(n + 5_000.0, within(1_000.0));
    }

    @Test
    @DisplayName("#88 정리는 상태와 그 방 멤버 넷(silence, 옛 resend·autoplay·runtime)을 지우고 여러 번 해도 같다")
    void cleanup() {
      initR1();
      for (String legacy : List.of("resend", "autoplay", "runtime")) {
        redis.opsForZSet().add(SyncRedisKeys.TIMERS, R1 + ":" + legacy, now());
      }
      schedule(RB, SyncTimerKind.SILENCE, now());

      assertThat(repository.cleanup(R1)).isTrue();
      assertThat(repository.cleanup(R1)).isFalse();
      assertThat(redis.hasKey(SyncRedisKeys.state(R1))).isFalse();
      assertThat(redis.opsForZSet().range(SyncRedisKeys.TIMERS, 0, -1))
          .containsExactly(SyncTimerKind.SILENCE.member(RB));
    }
  }

  @Nested
  @DisplayName("방 OTT(FDH-409)")
  class Ott {

    /** TVING 방 초기화 — A1 4127, TVING 영상 E003278306, 1,446초. */
    SyncScriptResult initTving(String roomId) {
      openRoom(roomId, U1, 0);
      return repository.init(
          new SyncInitArgs(
              roomId,
              17,
              4138,
              episodeJson(4127, 2, 1),
              "E003278306",
              1_446_000L,
              false,
              INTERVALS.idleMs(),
              RECHECK,
              OttProvider.TVING));
    }

    @Test
    @DisplayName(
        "FDH-409 케이스 44·45 스크립트 — TVING 초기화는 provider TVING·videoId만, 넷플릭스는 provider NETFLIX·videoId·netflixVideoId"
            + " 같은 값")
    void initWritesProvider() {
      initTving(R1);
      openRoom(RB, U1, 0);
      init(RB);

      assertThat(state(R1))
          .containsEntry("provider", "TVING")
          .containsEntry("videoId", "E003278306")
          .containsEntry("runtimeMs", "1446000")
          .doesNotContainKey("netflixVideoId");
      assertThat(state(RB))
          .containsEntry("provider", "NETFLIX")
          .containsEntry("videoId", "81004127")
          .containsEntry("netflixVideoId", "81004127");
    }

    @Test
    @DisplayName(
        "FDH-409 케이스 52 — hash TVING에 보고 NETFLIX는 DROPPED provider-mismatch, provider 없는 옛 hash에 NETFLIX는 받고 TVING은"
            + " DROPPED provider-mismatch이며 버린 보고는 상태를 바꾸지 않는다")
    void comparesProvider() {
      initTving(R1);
      Map<Object, Object> tvingBefore = state(R1);

      SyncScriptResult mismatch =
          report(R1, U1, 0, 1, 4127, 1_000, "PLAYING", "play", null, false, OttProvider.NETFLIX);

      assertThat(mismatch.code()).isEqualTo(SyncScriptCode.DROPPED);
      assertThat(mismatch.detail()).isEqualTo("provider-mismatch");
      assertThat(state(R1)).isEqualTo(tvingBefore);

      // 롤링 중 옛 태스크가 만든 상태 — provider 칸이 없다
      openRoom(RB, U1, 0);
      init(RB);
      hdel(RB, "provider");
      Map<Object, Object> legacyBefore = state(RB);
      SyncScriptResult legacyTving =
          report(RB, U1, 0, 1, 4127, 1_000, "PLAYING", "play", null, false, OttProvider.TVING);

      assertThat(legacyTving.code()).isEqualTo(SyncScriptCode.DROPPED);
      assertThat(legacyTving.detail()).isEqualTo("provider-mismatch");
      assertThat(state(RB)).isEqualTo(legacyBefore);

      SyncScriptResult legacyNetflix =
          report(RB, U1, 0, 1, 4127, 1_000, "PLAYING", "play", null, false, OttProvider.NETFLIX);

      assertThat(legacyNetflix.code()).isEqualTo(SyncScriptCode.OK);
    }

    @Test
    @DisplayName(
        "FDH-409 케이스 61 — 넷플릭스 다음 JSON(두 칸 같음)은 두 칸 HSET, TVING 다음 JSON(netflixVideoId null)은 videoId만 HSET하고"
            + " netflixVideoId를 지운다")
    void writesNextEpisodeVideo() {
      initR1();
      SyncScriptResult netflix =
          report(R1, U1, 0, 1, 4127, 3_000, "PLAYING", "episode", nextJson(4128), false);

      assertThat(netflix.code()).isEqualTo(SyncScriptCode.EPISODE);
      assertThat(state(R1))
          .containsEntry("videoId", "81004128")
          .containsEntry("netflixVideoId", "81004128");

      initTving(RB);
      hset(RB, "netflixVideoId", "81004127");
      SyncScriptResult tving =
          report(
              RB,
              U1,
              0,
              1,
              4127,
              3_000,
              "PLAYING",
              "episode",
              ("{\"type\":\"NEXT\",\"episode\":%s,\"videoId\":\"E003278307\","
                      + "\"netflixVideoId\":null,\"runtimeMs\":1446000,\"final\":false}")
                  .formatted(episodeJson(4128, 2, 2)),
              false,
              OttProvider.TVING);

      assertThat(tving.code()).isEqualTo(SyncScriptCode.EPISODE);
      assertThat(state(RB))
          .containsEntry("episode", episodeJson(4128, 2, 2))
          .containsEntry("videoId", "E003278307")
          .containsEntry("runtimeMs", "1446000")
          .doesNotContainKey("netflixVideoId");
    }
  }
}
