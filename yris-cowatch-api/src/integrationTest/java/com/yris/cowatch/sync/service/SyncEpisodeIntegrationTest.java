package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.syncstate.EpisodeChanged;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.sync.repository.SyncRedisKeys;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/** 회차 바뀜 보고·종료 회차 완료(SPEC §2 「회차 바뀜 보고」·「종료 회차 완료」, §5.4). 표시 이름의 {@code #n}은 SPEC §4 케이스 번호다. */
class SyncEpisodeIntegrationTest extends SyncIntegrationTestSupport {

  void awaitCounter(double expected, String name, String... tags) {
    awaitUntil(Duration.ofSeconds(5), () -> counter(name, tags) >= expected);
  }

  /** 버린 회차 보고 — 지표가 오를 때까지 기다린 뒤 조용한 창을 둔다. */
  void awaitDropped(double before, String reason) throws InterruptedException {
    awaitCounter(before + 1, "yris.sync.rejected", "reason", reason);
    Thread.sleep(QUIET.toMillis());
  }

  static String sequence(List<Object> events) {
    return String.join(
        " → ",
        events.stream()
            .map(
                e ->
                    switch (e) {
                      case EpisodeCompleted c -> "C" + c.episode().cowatchEpisodeId();
                      case EpisodeChanged c -> "X" + c.episode().cowatchEpisodeId();
                      default -> "?";
                    })
            .toList());
  }

  /** 방을 만들고 그 회차·재생 중·기본 보고 상태로 둔다(A1이면 번호 = ID − 4126). */
  void playingOn(String roomId, long episodeId) {
    onEpisode(roomId, episodeId);
    playing(roomId, 0, now() - 3_000);
    reportState(roomId);
  }

  @Test
  @DisplayName(
      "#61 다음 화 보고 — 4131에서 episode(81004132)면 4132 PLAYING 3,000, 방송 뒤 완료(4131) → 변경(4132)")
  void nextEpisode() throws Exception {
    r1Playing4131();
    long change = Long.parseLong(field(R1, "changeVersion"));
    Client u1 = connect(U1, R1);

    u1.send(R1, report("episode", 11, 0, "PLAYING", 3_000, 4131, "81004132"));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(R1).size() >= 2);

    Map<Object, Object> state = state(R1);
    long version = Long.parseLong(state.get("syncVersion").toString());
    long m = Long.parseLong(state.get("referenceAt").toString());
    assertThat(JSON.readTree(state.get("episode").toString()))
        .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4132,\"season\":2,\"episode\":6}"));
    assertThat(state)
        .containsEntry("netflixVideoId", "81004132")
        .containsEntry("runtimeMs", "1560000")
        .containsEntry("final", "0")
        .containsEntry("status", "PLAYING")
        .containsEntry("positionMs", "3000")
        .containsEntry("changeVersion", Long.toString(version));
    assertThat(version).isGreaterThan(change);
    Instant at = Instant.ofEpochMilli(m);
    assertThat(events.events(R1))
        .containsExactly(
            new EpisodeCompleted(R1, new EpisodeRef(4131, 2, 5), version, at),
            new EpisodeChanged(R1, new EpisodeRef(4132, 2, 6), version, at));
    long broadcastAt = bus.syncPublished(R1).getFirst().sequence();
    assertThat(
            events.recorded.stream()
                .mapToLong(SyncTestBeans.Recorded::sequence)
                .min()
                .orElseThrow())
        .isGreaterThan(broadcastAt);
    assertThat(bus.sync(R1)).singleElement().extracting(SyncWireState::cause).isEqualTo("episode");
  }

  @Test
  @DisplayName(
      "#65 회차 보고 중 작품 조회가 실패하면 버림 — 오류 프레임 0, 상태 그대로, 사건 0, WARN sync.unavailable(op catalog)")
  void catalogFailure() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    Map<Object, Object> before = state(R1);
    catalog.failure = new DataAccessResourceFailureException("catalog down");

    try (CapturedLogs logs = CapturedLogs.root()) {
      u1.send(R1, report("episode", 11, 0, "PLAYING", 3_000, 4131, "81004132"));
      awaitUntil(
          Duration.ofSeconds(5), () -> !SyncInitIntegrationTest.syncLogs(logs, "WARN").isEmpty());

      assertThat(SyncInitIntegrationTest.syncLogs(logs, "WARN"))
          .singleElement()
          .satisfies(
              e -> {
                assertThat(e.message()).isEqualTo("sync.unavailable");
                assertThat(e.keyValues()).containsEntry("op", "catalog");
              });
    }
    Thread.sleep(QUIET.toMillis());
    assertThat(state(R1)).isEqualTo(before);
    assertThat(events.events(R1)).isEmpty();
    assertThat(bus.sync(R1)).isEmpty();
    assertThat(u1.errors).isEmpty();
  }

  @Test
  @DisplayName(
      "#66 종료 회차(4138, final 1)에서 episode(81004139) — not-next-episode로 버림, sync-op 0회, 상태·예약 그대로, 방송 0, 사건 0")
  void episodeOnFinal() throws Exception {
    ensureState(R1, U2);
    playingOn(R1, 4138);
    Client u1 = connect(U1, R1);
    Map<Object, Object> before = state(R1);
    Long silenceBefore = silence(R1);
    repository.reset();
    double dropped = counter("yris.sync.rejected", "reason", "not-next-episode");

    u1.send(R1, report("episode", 11, 0, "PLAYING", 3_000, 4138, "81004139"));
    awaitDropped(dropped, "not-next-episode");

    assertThat(repository.opCalls("report")).isZero();
    assertThat(state(R1)).isEqualTo(before);
    assertThat(silence(R1)).isEqualTo(silenceBefore);
    assertThat(bus.sync(R1)).isEmpty();
    assertThat(events.events(R1)).isEmpty();
    assertThat(u1.errors).isEmpty();
  }

  @Test
  @DisplayName("#72 회차 보고 중 작품 조회가 빈 값이면 버림 — 상태 그대로, 사건 0")
  void titleRemoved() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    Map<Object, Object> before = state(R1);
    catalog.empty = Set.of(17L);
    double dropped = counter("yris.sync.rejected", "reason", "not-next-episode");

    u1.send(R1, report("episode", 11, 0, "PLAYING", 3_000, 4131, "81004132"));
    awaitDropped(dropped, "not-next-episode");

    assertThat(state(R1)).isEqualTo(before);
    assertThat(events.events(R1)).isEmpty();
  }

  @Test
  @DisplayName(
      "#73 가운데 링크 없음(Rb) — episode(81002303)면 2303·러닝타임 없음·final 1, 완료 2301 → 2302 → 변경 2303")
  void skipsMiddle() throws Exception {
    for (boolean zeroRuntime : List.of(false, true)) {
      catalog.a2ZeroRuntime = zeroRuntime;
      events.recorded.clear();
      UUID host = zeroRuntime ? U4 : U3;
      String rb = createRoom(host, 23, 2301, 2303);
      playing(rb, 0, now() - 3_000);
      reportState(rb);
      Client client = connect(host, rb);

      client.send(rb, report("episode", 11, 0, "PLAYING", 2_000, 2301, "81002303"));
      awaitUntil(Duration.ofSeconds(5), () -> events.events(rb).size() >= 3);

      assertThat(JSON.readTree(field(rb, "episode")))
          .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":2303,\"season\":1,\"episode\":3}"));
      assertThat(state(rb)).containsEntry("final", "1").doesNotContainKey("runtimeMs");
      assertThat(sequence(events.events(rb))).isEqualTo("C2301 → C2302 → X2303");
    }
  }

  @Test
  @DisplayName("#74·#109 범위 끝 링크 없음(Rd) — 4137로 넘어가면 final 1, 이어 완료면 완료 4137 → 4138, 방이 닫힌다")
  void skipsRangeEnd() throws Exception {
    catalog.a1Prime = true;
    String rd = createRoom(U3, 17, 4127, 4138);
    playingOn(rd, 4136);
    Client u3 = connect(U3, rd);

    u3.send(rd, report("episode", 11, 0, "PLAYING", 3_000, 4136, "81004137"));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(rd).size() >= 2);
    assertThat(episodeId(rd)).isEqualTo(4137);
    assertThat(field(rd, "final")).isEqualTo("1");

    events.recorded.clear();
    u3.send(rd, report("tick", 12, "PLAYING", 1_560_000, 4137));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(rd).size() >= 2);

    assertThat(bus.sync(rd).getLast().completed()).isTrue();
    assertThat(sequence(events.events(rd))).isEqualTo("C4137 → C4138");
    // #109 범위 끝 회차 완료로 방 도메인이 방을 닫고, 종료 사건이 동기화 키를 지운다.
    awaitUntil(Duration.ofSeconds(10), () -> syncKeys(rd) == 0);
    assertThat(rooms.delegate.find(rd))
        .get()
        .extracting(r -> r.status())
        .isEqualTo(RoomStatus.ENDED);
  }

  @Test
  @DisplayName(
      "#75 보고로 완료 — 4138 tick(1,560,000)은 completed·PAUSED·완료(4138) / Rb 2303 pause(ENDED)는 완료(2303)")
  void completesByReport() throws Exception {
    ensureState(R1, U2);
    playingOn(R1, 4138);
    long change = Long.parseLong(field(R1, "changeVersion"));
    Client u1 = connect(U1, R1);

    u1.send(R1, report("tick", 11, "PLAYING", 1_560_000, 4138));
    awaitUntil(Duration.ofSeconds(5), () -> !events.events(R1).isEmpty());

    SyncWireState sent = bus.sync(R1).getFirst();
    assertThat(bus.sync(R1)).hasSize(1);
    assertThat(sent.cause()).isEqualTo("tick");
    assertThat(sent.completed()).isTrue();
    assertThat(sent.status()).isEqualTo("PAUSED");
    assertThat(sent.positionMs()).isEqualTo(1_560_000);
    assertThat(sent.changeVersion()).isEqualTo(change);
    assertThat(events.events(R1))
        .singleElement()
        .isInstanceOfSatisfying(
            EpisodeCompleted.class,
            c -> assertThat(c.episode()).isEqualTo(new EpisodeRef(4138, 2, 12)));
    awaitUntil(Duration.ofSeconds(10), () -> syncKeys(R1) == 0);

    String rb = createRoom(U3, 23, 2301, 2303);
    hset(
        rb,
        "episode",
        "{\"cowatchEpisodeId\":2303,\"season\":1,\"episode\":3}",
        "videoId",
        "81002303",
        "netflixVideoId",
        "81002303",
        "final",
        "1");
    hdel(rb, "runtimeMs");
    playing(rb, 0, now() - 3_000);
    reportState(rb);
    long rbChange = Long.parseLong(field(rb, "changeVersion"));
    Client u3 = connect(U3, rb);

    u3.send(rb, report("pause", 11, "ENDED", 1_500_000, 2303));
    awaitUntil(Duration.ofSeconds(5), () -> !events.events(rb).isEmpty());

    SyncWireState ended = bus.sync(rb).getFirst();
    assertThat(ended.cause()).isEqualTo("pause");
    assertThat(ended.completed()).isTrue();
    assertThat(ended.status()).isEqualTo("PAUSED");
    assertThat(ended.positionMs()).isEqualTo(1_500_000);
    assertThat(ended.changeVersion()).isGreaterThan(rbChange);
    assertThat(sequence(events.events(rb))).isEqualTo("C2303");
    awaitUntil(Duration.ofSeconds(10), () -> syncKeys(rb) == 0);
  }

  @Test
  @DisplayName(
      "#112 확인 뒤 방장 바뀜 — 작품 조회 중 A 방장이 U2·버전 1이 되면 U1 episode는 not-host로 버림, 회차 그대로, 방송 0, 사건 0")
  void hostChangedAfterPreCheck() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    catalog.reset();
    catalog.hook =
        () ->
            redis
                .opsForHash()
                .putAll(
                    SyncRedisKeys.roomInfo(R1),
                    Map.of("hostId", U2.toString(), "hostVersion", "1"));
    double dropped = counter("yris.sync.rejected", "reason", "not-host");

    u1.send(R1, report("episode", 11, 0, "PLAYING", 3_000, 4131, "81004132"));
    awaitDropped(dropped, "not-host");

    assertThat(catalog.calls).hasValue(1);
    assertThat(repository.opCalls("report")).isEqualTo(1);
    assertThat(episodeId(R1)).isEqualTo(4131);
    assertThat(bus.sync(R1)).isEmpty();
    assertThat(events.events(R1)).isEmpty();
  }

  @Test
  @DisplayName("#116 범위 끝이 목록에 없는 완료 — 목록에 4138 없음·조회 예외 모두 완료 4137 → {4138, null, null}, 방이 닫힌다")
  void rangeEndAbsentCompletes() throws Exception {
    catalog.a1Prime = true;
    for (boolean failure : List.of(false, true)) {
      events.recorded.clear();
      UUID host = failure ? U4 : U3;
      String rd = createRoom(host, 17, 4127, 4138);
      playingOn(rd, 4137);
      hset(rd, "final", "1");
      if (failure) {
        // 완료 사건의 조회 한 번만 실패시킨다 — 방 도메인의 종료 처리도 방 찾기에서 작품을 조회한다.
        AtomicBoolean failed = new AtomicBoolean();
        catalog.hook =
            () -> {
              if (failed.compareAndSet(false, true)) {
                throw new DataAccessResourceFailureException("catalog down");
              }
            };
      } else {
        catalog.a1Absent = Set.of(4138L);
      }
      Client client = connect(host, rd);

      client.send(rd, report("tick", 11, "PLAYING", 1_560_000, 4137));
      awaitUntil(Duration.ofSeconds(5), () -> events.events(rd).size() >= 2);

      assertThat(bus.sync(rd).getFirst().completed()).isTrue();
      assertThat(events.events(rd))
          .extracting(e -> ((EpisodeCompleted) e).episode())
          .containsExactly(new EpisodeRef(4137, 2, 11), new EpisodeRef(4138, null, null));
      awaitUntil(Duration.ofSeconds(10), () -> syncKeys(rd) == 0);
      assertThat(rooms.delegate.find(rd))
          .get()
          .extracting(r -> r.status())
          .isEqualTo(RoomStatus.ENDED);
      catalog.hook = null;
      catalog.a1Absent = Set.of();
    }
  }

  @Test
  @DisplayName(
      "#120 새 조회가 FINAL — 4131(final 0)이어도 작품 조회에서 4132~4138이 MISSING이면 episode(81004132)는 not-next-episode로 버림, 사건 0")
  void newCalculationFinal() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    Map<Object, Object> before = state(R1);
    catalog.a1Missing = Set.of(4132L, 4133L, 4134L, 4135L, 4136L, 4137L, 4138L);
    double dropped = counter("yris.sync.rejected", "reason", "not-next-episode");

    u1.send(R1, report("episode", 11, 0, "PLAYING", 3_000, 4131, "81004132"));
    awaitDropped(dropped, "not-next-episode");

    assertThat(state(R1)).isEqualTo(before);
    assertThat(events.events(R1)).isEmpty();
  }

  @Test
  @DisplayName(
      "#144 다음이 아닌 영상 — 81004133·81004130·99999999는 not-next-episode로 버림, sync-op 0회, 사건 0")
  void notNextVideo() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    repository.reset();
    double dropped = counter("yris.sync.rejected", "reason", "not-next-episode");

    int seq = 11;
    for (String video : List.of("81004133", "81004130", "99999999")) {
      u1.send(R1, report("episode", seq++, 0, "PLAYING", 3_000, 4131, video));
    }
    awaitCounter(dropped + 3, "yris.sync.rejected", "reason", "not-next-episode");
    Thread.sleep(QUIET.toMillis());

    assertThat(counter("yris.sync.rejected", "reason", "not-next-episode")).isEqualTo(dropped + 3);
    assertThat(repository.opCalls("report")).isZero();
    assertThat(episodeId(R1)).isEqualTo(4131);
    assertThat(events.events(R1)).isEmpty();
  }

  @Test
  @DisplayName("#148 호출 수 — tick은 isHost·sync-op 1 / episode는 읽기·작품 조회 1 더 / 완료는 사건용 작품 조회 1 더")
  void callCounts() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    rooms.reset();
    repository.reset();
    catalog.reset();

    u1.send(R1, report("tick", 11, "PLAYING", 727_000, 4131));
    awaitUntil(Duration.ofSeconds(5), () -> repository.opCalls("report") == 1);
    Thread.sleep(200);
    assertThat(rooms.isHostCalls).hasValue(1);
    assertThat(repository.opCalls("report")).isEqualTo(1);
    assertThat(repository.readCalls()).isZero();
    assertThat(catalog.calls).hasValue(0);

    rooms.reset();
    repository.reset();
    u1.send(R1, report("episode", 12, 0, "PLAYING", 3_000, 4131, "81004132"));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(R1).size() >= 2);
    assertThat(rooms.isHostCalls).hasValue(1);
    assertThat(repository.inboundReads()).isEqualTo(1);
    // 첫 조회가 이 보고의 것이다(뒤의 조회는 방 도메인이 회차 사건을 받아 한 것이다).
    assertThat(catalog.threads.getFirst()).startsWith("realtime-inbound-");
    assertThat(catalog.inboundCalls()).isEqualTo(1);
    assertThat(repository.opCalls("report")).isEqualTo(1);

    // 앞 회차 사건을 받은 방 도메인 리스너의 작품 조회가 끝나기를 기다린다.
    Thread.sleep(QUIET.toMillis());
    onEpisode(R1, 4138);
    rooms.reset();
    repository.reset();
    catalog.reset();
    u1.send(R1, report("tick", 13, "PLAYING", 1_560_000, 4138));
    awaitUntil(
        Duration.ofSeconds(5),
        () ->
            events.events(R1).stream()
                .anyMatch(
                    e ->
                        e instanceof EpisodeCompleted c && c.episode().cowatchEpisodeId() == 4138));
    assertThat(rooms.isHostCalls).hasValue(1);
    assertThat(repository.opCalls("report")).isEqualTo(1);
    assertThat(repository.inboundReads()).isZero();
    assertThat(catalog.threads.getFirst()).startsWith("realtime-inbound-");
    assertThat(catalog.inboundCalls()).isEqualTo(1);
    awaitUntil(Duration.ofSeconds(10), () -> syncKeys(R1) == 0);
  }

  @Test
  @DisplayName("#105 회차 보고와 완료 사건의 작품 조회는 STOMP 수신 스레드에서 한다")
  void catalogOnInboundThread() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    catalog.reset();

    u1.send(R1, report("episode", 11, 0, "PLAYING", 3_000, 4131, "81004132"));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(R1).size() >= 2);

    assertThat(catalog.threads.getFirst()).startsWith("realtime-inbound-");
  }
}
