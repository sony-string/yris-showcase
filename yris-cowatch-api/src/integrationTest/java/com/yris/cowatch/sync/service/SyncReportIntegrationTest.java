package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.sync.repository.SyncRedisKeys;
import com.yris.cowatch.sync.repository.SyncTimerKind;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * 방장 보고 STOMP(SPEC §2 「방장 보고」·「서버 하한」·「보고 간격 n」·「재생 상태」). 표시 이름의 {@code #n}은 SPEC §4 케이스 번호다.
 *
 * <p>보고는 어떤 결과도 오류 큐로 가지 않으므로, 버린 보고는 지표·로그가 바뀔 때까지 기다린 뒤 「바뀐 것 없음」을 본다.
 */
class SyncReportIntegrationTest extends SyncIntegrationTestSupport {

  @Autowired SyncStateProvider provider;
  @Autowired SyncLifecycleListener listener;

  void awaitBroadcasts(String roomId, int count) {
    awaitUntil(Duration.ofSeconds(5), () -> bus.sync(roomId).size() >= count);
  }

  void awaitCounter(double expected, String name, String... tags) {
    awaitUntil(Duration.ofSeconds(5), () -> counter(name, tags) >= expected);
  }

  long referenceAt(String roomId) {
    return Long.parseLong(field(roomId, "referenceAt"));
  }

  long version(String roomId, String name) {
    return Long.parseLong(field(roomId, name));
  }

  static void assertNoErrors(Client... clients) throws InterruptedException {
    Thread.sleep(QUIET.toMillis());
    for (Client client : clients) {
      assertThat(client.errors).as("오류 프레임").isEmpty();
    }
  }

  @Test
  @DisplayName(
      "#16 재생 시작 — 준비중에서 play(seq 2)면 PLAYING 0·changeVersion = 새 버전·순번 2·n 5000·침묵 M + 90,000·방송 1회")
  void playStarts() throws Exception {
    ensureState(R1, U2);
    hset(R1, "hostReporting", "1", "reportHostVersion", "0", "reportSeq", "1");
    Client u1 = connect(U1, R1);

    u1.send(R1, report("play", 2, "PLAYING", 0, 4127));
    awaitBroadcasts(R1, 1);

    Map<Object, Object> state = state(R1);
    long m = referenceAt(R1);
    assertThat(state)
        .containsEntry("status", "PLAYING")
        .containsEntry("positionMs", "0")
        .containsEntry("lastCause", "play")
        .containsEntry("reportSeq", "2")
        .containsEntry("reportIntervalMs", "5000")
        .containsEntry("changeVersion", state.get("syncVersion"));
    assertThat(silence(R1)).isEqualTo(m + 90_000);
    assertThat(bus.sync(R1)).singleElement().extracting(SyncWireState::cause).isEqualTo("play");
    assertNoErrors(u1);
  }

  @Test
  @DisplayName("#20 멈춤 — PAUSED 724,000, changeVersion 오름, n 30000, 침묵 M + 90,000, 방송 1회(pause)")
  void pause() throws Exception {
    r1Playing4131();
    long changeBefore = version(R1, "syncVersion");
    Client u1 = connect(U1, R1);

    u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
    awaitBroadcasts(R1, 1);

    long m = referenceAt(R1);
    assertThat(state(R1))
        .containsEntry("status", "PAUSED")
        .containsEntry("positionMs", "724000")
        .containsEntry("reportIntervalMs", "30000");
    assertThat(version(R1, "changeVersion")).isGreaterThan(changeBefore);
    assertThat(silence(R1)).isEqualTo(m + 90_000);
    SyncWireState sent = bus.sync(R1).getFirst();
    assertThat(bus.sync(R1)).hasSize(1);
    assertThat(sent.cause()).isEqualTo("pause");
    assertThat(sent.reportIntervalMs()).isEqualTo(30_000);
  }

  @Test
  @DisplayName("#28 방장 아닌 U2의 여덟 원인 보고 — 각각 버림, 상태 그대로, 방송 0, 오류 프레임 0, rejected{not-host} +8")
  void notHost() throws Exception {
    r1Playing4131();
    Client u2 = connect(U2, R1);
    Map<Object, Object> before = state(R1);
    double rejected = counter("yris.sync.rejected", "reason", "not-host");

    int seq = 11;
    for (String cause :
        List.of("tick", "play", "pause", "seek", "buffer", "ad", "episode", "newhost")) {
      u2.send(R1, report(cause, seq++, "PLAYING", 10, 4131));
    }
    awaitCounter(rejected + 8, "yris.sync.rejected", "reason", "not-host");

    assertThat(counter("yris.sync.rejected", "reason", "not-host")).isEqualTo(rejected + 8);
    assertThat(state(R1)).isEqualTo(before);
    assertThat(bus.sync(R1)).isEmpty();
    assertNoErrors(u2);
  }

  @Test
  @DisplayName("#31 같은 (방장 버전 0, 순번 11) 두 번 — 둘째는 stale로 버림, 버전 V 그대로, 방송 0 더, 오류 프레임 0")
  void sameSeqTwice() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
    awaitBroadcasts(R1, 1);
    long v = version(R1, "syncVersion");
    double stale = counter("yris.sync.rejected", "reason", "stale");

    u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
    awaitCounter(stale + 1, "yris.sync.rejected", "reason", "stale");

    assertThat(version(R1, "syncVersion")).isEqualTo(v);
    assertThat(bus.sync(R1)).hasSize(1);
    assertNoErrors(u1);
  }

  @Test
  @DisplayName(
      "#44 오류 프레임 없음 — U1 c1 형식 위반·순번 역행, U2 보고 → c1·c2·U2 오류 프레임 0, INFO sync.rejected 3줄")
  void noErrorFrames() throws Exception {
    r1Playing4131();
    Client c1 = connect(U1, R1);
    Client c2 = connect(U1, R1);
    Client u2 = connect(U2, R1);

    try (CapturedLogs logs = CapturedLogs.root()) {
      c1.send(R1, "{\"type\":\"report\",\"seq\":\"x\"}");
      c1.send(R1, report("seek", 5, "PLAYING", 10, 4131));
      u2.send(R1, report("tick", 11, "PLAYING", 10, 4131));
      awaitUntil(Duration.ofSeconds(5), () -> rejectedLines(logs).size() >= 3);

      assertThat(rejectedLines(logs))
          .extracting(e -> e.keyValues().get("reason"))
          .containsExactlyInAnyOrder("invalid-request", "stale", "not-host");
    }
    assertNoErrors(c1, c2, u2);
  }

  static List<CapturedLogs.Event> rejectedLines(CapturedLogs logs) {
    return SyncInitIntegrationTest.syncLogs(logs, "INFO").stream()
        .filter(e -> e.message().equals("sync.rejected"))
        .toList();
  }

  @Test
  @DisplayName(
      "#102 버린 보고·저장만·교체 UNCHANGED·침묵 SKIPPED·GONE은 방송 0, 받아들인 보고는 방송 1회이고 보낸 세션에 따로 보내는 메시지 0")
  void broadcastOnlyAfterAccept() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    double stale = counter("yris.sync.rejected", "reason", "stale");
    double stored = counter("yris.sync.op", "type", "tick", "result", "stored");

    u1.send(R1, report("tick", 5, "PLAYING", 10, 4131));
    awaitCounter(stale + 1, "yris.sync.rejected", "reason", "stale");
    hset(R1, "lastBroadcastAt", Long.toString(now() - 1_000));
    u1.send(R1, report("tick", 11, "PLAYING", 727_000, 4131));
    awaitCounter(stored + 1, "yris.sync.op", "type", "tick", "result", "stored");
    listener.hostChanged(new HostChanged(R1, U1, 0, "GRACE_EXPIRED", Instant.now()));
    hset(R1, "hostReporting", "0");
    schedule(R1, SyncTimerKind.SILENCE, now() - 10);
    sweeper.sweepOnce();
    assertThat(silence(R1)).isGreaterThan(now());
    schedule(R1, SyncTimerKind.SILENCE, now() - 10);
    repository.beforeOp(args -> schedule(R1, SyncTimerKind.SILENCE, now() + 600_000));
    sweeper.sweepOnce();
    repository.beforeOp(null);
    Thread.sleep(QUIET.toMillis());
    assertThat(bus.syncPublished(R1)).isEmpty();

    u1.send(R1, report("pause", 12, "PAUSED", 728_000, 4131));
    awaitBroadcasts(R1, 1);
    Thread.sleep(QUIET.toMillis());

    assertThat(bus.syncPublished(R1)).hasSize(1);
    assertThat(u1.sync).hasSize(1);
    assertThat(u1.errors).isEmpty();
  }

  @Test
  @DisplayName(
      "#103 로그 — 멈춤은 sync.change 1줄(칸 아홉), 방장 아닌 tick은 sync.rejected 1줄, 방송한 tick은 없음, 토큰·원문 0")
  void logs() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    Client u2 = connect(U2, R1);
    try (CapturedLogs logs = CapturedLogs.root()) {
      u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
      awaitBroadcasts(R1, 1);
      u2.send(R1, report("tick", 12, "PAUSED", 724_000, 4131));
      awaitUntil(Duration.ofSeconds(5), () -> rejectedLines(logs).size() == 1);
      hset(R1, "lastBroadcastAt", Long.toString(now() - 20_000));
      u1.send(R1, report("tick", 12, "PAUSED", 724_000, 4131));
      awaitBroadcasts(R1, 2);

      List<CapturedLogs.Event> info = SyncInitIntegrationTest.syncLogs(logs, "INFO");
      assertThat(info)
          .extracting(CapturedLogs.Event::message)
          .containsExactly("sync.change", "sync.rejected");
      assertThat(info.get(0).keyValues())
          .containsOnlyKeys(
              "roomId",
              "cause",
              "syncVersion",
              "changeVersion",
              "status",
              "cowatchEpisodeId",
              "hostVersion",
              "seq",
              "userId")
          .containsEntry("roomId", R1)
          .containsEntry("cause", "pause")
          .containsEntry("status", "PAUSED")
          .containsEntry("cowatchEpisodeId", 4131L)
          .containsEntry("hostVersion", 0L)
          .containsEntry("seq", 11L)
          .containsEntry("userId", U1);
      assertThat(info.get(1).keyValues())
          .containsEntry("reason", "not-host")
          .containsEntry("cause", "tick")
          .containsEntry("userId", U2);
      assertThat(logs.fullTexts().stream().filter(t -> t.contains("com.yris.cowatch.sync")))
          .noneMatch(
              t -> t.contains("Bearer") || t.contains("Authorization") || t.contains("{\"type\""));
    }
  }

  @Test
  @DisplayName(
      "#104 지표 — op{pause, accepted}·op{tick, dropped}·op{tick, stored}·rejected{not-host}·timer{silence, ok} 각 +1")
  void metrics() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    Client u2 = connect(U2, R1);
    double accepted = counter("yris.sync.op", "type", "pause", "result", "accepted");
    double dropped = counter("yris.sync.op", "type", "tick", "result", "dropped");
    double stored = counter("yris.sync.op", "type", "tick", "result", "stored");
    double notHost = counter("yris.sync.rejected", "reason", "not-host");
    double silenceOk = counter("yris.sync.timer", "type", "silence", "result", "ok");

    u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
    awaitBroadcasts(R1, 1);
    u2.send(R1, report("tick", 12, "PAUSED", 724_000, 4131));
    awaitCounter(dropped + 1, "yris.sync.op", "type", "tick", "result", "dropped");
    u1.send(R1, report("tick", 12, "PAUSED", 724_000, 4131));
    awaitCounter(stored + 1, "yris.sync.op", "type", "tick", "result", "stored");
    schedule(R1, SyncTimerKind.SILENCE, now() - 10);
    sweeper.sweepOnce();

    assertThat(counter("yris.sync.op", "type", "pause", "result", "accepted"))
        .isEqualTo(accepted + 1);
    assertThat(counter("yris.sync.op", "type", "tick", "result", "dropped")).isEqualTo(dropped + 1);
    assertThat(counter("yris.sync.op", "type", "tick", "result", "stored")).isEqualTo(stored + 1);
    assertThat(counter("yris.sync.rejected", "reason", "not-host")).isEqualTo(notHost + 1);
    assertThat(counter("yris.sync.timer", "type", "silence", "result", "ok"))
        .isEqualTo(silenceOk + 1);
  }

  @Test
  @DisplayName("#105 보고의 방장 확인(isHost)은 STOMP 수신 스레드에서 한다")
  void reportOnInboundThread() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    rooms.reset();

    u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
    awaitBroadcasts(R1, 1);

    assertThat(rooms.isHostThreads).singleElement().asString().startsWith("realtime-inbound-");
  }

  @Test
  @DisplayName(
      "#111 방장 아닌 U2의 episode·play는 먼저 버림 — isHost 1회, hostVersion·읽기·sync-op·작품 조회·방 찾기 0회, 변화 0, 이어 U1 episode는 받아들임")
  void nonHostDroppedFirst() throws Exception {
    r1Playing4131();
    Client u2 = connect(U2, R1);
    Client u1 = connect(U1, R1);
    Map<Object, Object> before = state(R1);
    Long silenceBefore = silence(R1);
    double notHost = counter("yris.sync.rejected", "reason", "not-host");
    catalog.reset();
    rooms.reset();
    repository.reset();

    u2.send(R1, report("episode", 11, 0, "PLAYING", 3_000, 4131, "81004132"));
    awaitCounter(notHost + 1, "yris.sync.rejected", "reason", "not-host");

    assertThat(rooms.isHostCalls).hasValue(1);
    assertThat(rooms.hostVersionCalls).hasValue(0);
    assertThat(repository.readCalls()).isZero();
    assertThat(repository.opCalls("report")).isZero();
    assertThat(catalog.calls).hasValue(0);
    assertThat(rooms.finds).hasValue(0);
    assertThat(state(R1)).isEqualTo(before);
    assertThat(silence(R1)).isEqualTo(silenceBefore);

    u1.send(R1, report("episode", 11, 0, "PLAYING", 3_000, 4131, "81004132"));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(R1).size() >= 2);
    assertThat(episodeId(R1)).isEqualTo(4132);
    assertThat(bus.sync(R1)).singleElement().extracting(SyncWireState::cause).isEqualTo("episode");
    assertNoErrors(u1, u2);
  }

  @Test
  @DisplayName(
      "#111 B 키를 지운 열린 방의 방장 아닌 U2 play는 초기화 없이 버림 — isHost 1회, 읽기·sync-op·작품 조회·방 찾기 0회, B 키 0")
  void nonHostWithoutStateSkipsInit() throws Exception {
    ensureState(R1, U2);
    Client u2 = connect(U2, R1);
    repository.cleanup(R1);
    assertThat(syncKeys(R1)).isZero();
    double notHost = counter("yris.sync.rejected", "reason", "not-host");
    catalog.reset();
    rooms.reset();
    repository.reset();

    u2.send(R1, report("play", 1, "PLAYING", 0, 4127));
    awaitCounter(notHost + 1, "yris.sync.rejected", "reason", "not-host");

    assertThat(rooms.isHostCalls).hasValue(1);
    assertThat(rooms.hostVersionCalls).hasValue(0);
    assertThat(repository.readCalls()).isZero();
    assertThat(repository.opCalls("report")).isZero();
    assertThat(catalog.calls).hasValue(0);
    assertThat(rooms.finds).hasValue(0);
    assertThat(syncKeys(R1)).isZero();
    assertThat(bus.sync(R1)).isEmpty();
  }

  @Test
  @DisplayName("#115 JSON 아닌 본문 뒤 {} — 오류 프레임 0, sync.rejected 2줄(invalid-request·U1), 두 지표 각 +2")
  void unreadableBody() throws Exception {
    ensureState(R1, U2);
    Client c1 = connect(U1, R1);
    double reason = counter("yris.sync.rejected", "reason", "invalid-request");
    double op = counter("yris.sync.op", "type", "unknown", "result", "dropped");

    try (CapturedLogs logs = CapturedLogs.root()) {
      c1.send(R1, "not json");
      c1.send(R1, "{}");
      awaitUntil(Duration.ofSeconds(5), () -> rejectedLines(logs).size() >= 2);

      assertThat(rejectedLines(logs))
          .extracting(e -> e.keyValues().get("reason"), e -> e.keyValues().get("userId"))
          .containsExactly(tuple("invalid-request", U1), tuple("invalid-request", U1));
    }
    assertThat(counter("yris.sync.rejected", "reason", "invalid-request")).isEqualTo(reason + 2);
    assertThat(counter("yris.sync.op", "type", "unknown", "result", "dropped")).isEqualTo(op + 2);
    assertNoErrors(c1);
  }

  @Test
  @DisplayName("#117 형식이 틀린 요청 ID(c9f2)로 맞는 pause — 받아들임, 방송 1회, 오류 프레임 0, 로그에 requestId 칸 없음")
  void malformedRequestIdIgnored() throws Exception {
    r1Playing4131();
    Client c1 = connect(U1, R1);

    try (CapturedLogs logs = CapturedLogs.root()) {
      c1.send(R1, "c9f2", report("pause", 11, "PAUSED", 724_000, 4131));
      awaitBroadcasts(R1, 1);

      assertThat(SyncInitIntegrationTest.syncLogs(logs, "INFO"))
          .allSatisfy(e -> assertThat(e.keyValues()).doesNotContainKey("requestId"));
    }
    assertThat(bus.sync(R1)).hasSize(1);
    assertNoErrors(c1);
  }

  @Test
  @DisplayName(
      "#122 주기 보고 바로 방송 — tick이면 위치·버전 갱신, changeVersion·lastCause 그대로, 마지막 방송 = M, 방송 1회(tick)")
  void tickBroadcastsAtOnce() throws Exception {
    r1Playing4131();
    hset(R1, "lastCause", "play");
    long change = version(R1, "changeVersion");
    long before = version(R1, "syncVersion");
    Client u1 = connect(U1, R1);

    u1.send(R1, report("tick", 11, "PLAYING", 750_000, 4131));
    awaitBroadcasts(R1, 1);

    long m = referenceAt(R1);
    assertThat(state(R1))
        .containsEntry("positionMs", "750000")
        .containsEntry("lastCause", "play")
        .containsEntry("reportSeq", "11")
        .containsEntry("lastBroadcastAt", Long.toString(m));
    assertThat(version(R1, "changeVersion")).isEqualTo(change);
    assertThat(version(R1, "syncVersion")).isGreaterThan(before);
    SyncWireState sent = bus.sync(R1).getFirst();
    assertThat(sent.cause()).isEqualTo("tick");
    assertThat(sent.changeVersion()).isEqualTo(change);
  }

  @Test
  @DisplayName("#124 저장만 한 뒤 조회 — positionMs·reportSeq·syncVersion이 저장한 값 기준")
  void restAfterStored() throws Exception {
    r1Playing4131();
    hset(R1, "lastBroadcastAt", Long.toString(now() - 1_000));
    Client u1 = connect(U1, R1);

    u1.send(R1, report("tick", 11, "PLAYING", 750_000, 4131));
    awaitUntil(Duration.ofSeconds(5), () -> "11".equals(field(R1, "reportSeq")));
    long m = referenceAt(R1);
    long stored = version(R1, "syncVersion");

    JsonNode body = JSON.readTree(getSync(R1, U2).body());

    long at = Instant.parse(body.get("referenceAt").asString()).toEpochMilli();
    assertThat(body.get("positionMs").asLong()).isEqualTo(750_000 + (at - m));
    assertThat(body.get("reportSeq").asLong()).isEqualTo(11);
    assertThat(body.get("syncVersion").asLong()).isEqualTo(stored);
    assertThat(bus.sync(R1)).isEmpty();
  }

  @Test
  @DisplayName(
      "#127 주기 방송에 마지막 바뀜 — pause(V1) 뒤 tick 방송은 changeVersion V1·syncVersion > V1, REST cause pause")
  void tickCarriesLastChange() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
    awaitBroadcasts(R1, 1);
    long v1 = version(R1, "changeVersion");
    hset(R1, "lastBroadcastAt", Long.toString(now() - 20_000));

    u1.send(R1, report("tick", 12, "PAUSED", 724_000, 4131));
    awaitBroadcasts(R1, 2);

    SyncWireState tick = bus.sync(R1).getLast();
    assertThat(tick.cause()).isEqualTo("tick");
    assertThat(tick.changeVersion()).isEqualTo(v1);
    assertThat(tick.syncVersion()).isGreaterThan(v1);
    assertThat(JSON.readTree(getSync(R1, U2).body()).get("cause").asString()).isEqualTo("pause");
  }

  @Test
  @DisplayName(
      "#129 같은 방장 패널 둘 — c2 newhost(seq 1) 받아들임 → c1 tick(seq 413) 받아들임 → c2 tick(seq 2) stale, 방 위치는 c2 → c1")
  void twoPanelsOfSameHost() throws Exception {
    r1Playing4131();
    hset(R1, "reportSeq", "412");
    Client c1 = connect(U1, R1);
    Client c2 = connect(U1, R1);
    double stale = counter("yris.sync.rejected", "reason", "stale");

    c2.send(R1, report("newhost", 1, "PLAYING", 100_000, 4131));
    awaitUntil(Duration.ofSeconds(5), () -> "1".equals(field(R1, "reportSeq")));
    assertThat(field(R1, "positionMs")).isEqualTo("100000");

    c1.send(R1, report("tick", 413, "PLAYING", 800_000, 4131));
    awaitUntil(Duration.ofSeconds(5), () -> "413".equals(field(R1, "reportSeq")));
    assertThat(field(R1, "positionMs")).isEqualTo("800000");

    c2.send(R1, report("tick", 2, "PLAYING", 102_000, 4131));
    awaitCounter(stale + 1, "yris.sync.rejected", "reason", "stale");
    assertThat(state(R1)).containsEntry("reportSeq", "413").containsEntry("positionMs", "800000");
    assertNoErrors(c1, c2);
  }

  @Test
  @DisplayName(
      "#136 바뀜 방송에 새 n — 재생 중 n 5000에서 pause면 방송 1회(pause·reportIntervalMs 30000), interval 방송 0")
  void changeCarriesInterval() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);

    u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
    awaitBroadcasts(R1, 1);
    Thread.sleep(QUIET.toMillis());

    assertThat(bus.sync(R1))
        .singleElement()
        .satisfies(
            s -> {
              assertThat(s.cause()).isEqualTo("pause");
              assertThat(s.reportIntervalMs()).isEqualTo(30_000);
            });
    assertThat(broadcasts(R1, "interval")).isEmpty();
  }

  @Test
  @DisplayName(
      "#139 버퍼링 — buffer면 playing false·위치 750,000 고정·n 30000·changeVersion 오름, 이어 play면 PLAYING")
  void buffering() throws Exception {
    r1Playing4131();
    long change = version(R1, "changeVersion");
    Client u1 = connect(U1, R1);

    u1.send(R1, report("buffer", 11, "BUFFERING", 750_000, 4131));
    awaitBroadcasts(R1, 1);
    Thread.sleep(200);

    assertThat(field(R1, "status")).isEqualTo("BUFFERING");
    assertThat(version(R1, "changeVersion")).isGreaterThan(change);
    SyncWireState sent = bus.sync(R1).getFirst();
    assertThat(sent.playing()).isFalse();
    assertThat(sent.positionMs()).isEqualTo(750_000);
    assertThat(sent.reportIntervalMs()).isEqualTo(30_000);
    assertThat(JSON.readTree(getSync(R1, U2).body()).get("positionMs").asLong()).isEqualTo(750_000);

    u1.send(R1, report("play", 12, "PLAYING", 750_000, 4131));
    awaitBroadcasts(R1, 2);
    assertThat(field(R1, "status")).isEqualTo("PLAYING");
  }

  @Test
  @DisplayName(
      "#140 광고 — ad(AD, 750,000)면 status AD, 방송 cause ad·playing false, current()의 playing false")
  void advertisement() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);

    u1.send(R1, report("ad", 11, "AD", 750_000, 4131));
    awaitBroadcasts(R1, 1);

    assertThat(field(R1, "status")).isEqualTo("AD");
    SyncWireState sent = bus.sync(R1).getFirst();
    assertThat(sent.cause()).isEqualTo("ad");
    assertThat(sent.status()).isEqualTo("AD");
    assertThat(sent.playing()).isFalse();
    assertThat(provider.current(R1)).get().satisfies(s -> assertThat(s.playing()).isFalse());
  }

  @Test
  @DisplayName(
      "#8 끝난 방(A 상태 없음, RDS ENDED) — U1 tick은 isHost false로 버림, hostVersion·방 찾기·읽기·sync-op 0회, 오류 프레임 0, B 키 그대로")
  void endedRoom() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    rooms.reset();
    findAnswersEnded(R1);
    dropRoomInfo(R1);
    repository.reset();
    double notHost = counter("yris.sync.rejected", "reason", "not-host");

    u1.send(R1, report("tick", 11, "PLAYING", 750_000, 4131));
    awaitCounter(notHost + 1, "yris.sync.rejected", "reason", "not-host");

    assertThat(rooms.isHostCalls).hasValue(1);
    assertThat(rooms.hostVersionCalls).hasValue(0);
    assertThat(rooms.finds).hasValue(0);
    assertThat(repository.readCalls()).isZero();
    assertThat(repository.opCalls("report")).isZero();
    assertThat(syncKeys(R1)).isEqualTo(2);
    assertNoErrors(u1);
  }

  @Test
  @DisplayName(
      "#89 방 끝 사건 뒤(A 상태 없음, RDS ENDED) U1 tick — isHost false로 버림, sync-op 0회, B 키 0, 오류 프레임 0")
  void afterRoomEnded() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    findAnswersEnded(R1);
    publisher.publishEvent(new RoomEnded(R1, "EMPTY_TIMEOUT", Instant.now()));
    dropRoomInfo(R1);
    awaitUntil(Duration.ofSeconds(5), () -> syncKeys(R1) == 0);
    repository.reset();
    double notHost = counter("yris.sync.rejected", "reason", "not-host");

    u1.send(R1, report("tick", 11, "PLAYING", 750_000, 4131));
    awaitCounter(notHost + 1, "yris.sync.rejected", "reason", "not-host");

    assertThat(repository.opCalls("report")).isZero();
    assertThat(syncKeys(R1)).isZero();
    assertNoErrors(u1);
  }

  @Test
  @DisplayName(
      "#95 상태 없는 보고 — newhost(4127)는 초기화 뒤 반영(준비중 유지)·방송 1회 / tick(4131)은 episode-mismatch")
  void reportWithoutState() throws Exception {
    ensureState(R1, U2);
    Client u1 = connect(U1, R1);
    repository.cleanup(R1);
    double created = counter("yris.sync.init", "trigger", "report", "result", "created");

    u1.send(R1, report("newhost", 1, "PAUSED", 0, 4127));
    awaitBroadcasts(R1, 1);

    assertThat(state(R1))
        .containsEntry("status", "PREPARING")
        .containsEntry("hostReporting", "1")
        .containsEntry("reportSeq", "1");
    assertThat(bus.sync(R1)).singleElement().extracting(SyncWireState::cause).isEqualTo("newhost");
    assertThat(counter("yris.sync.init", "trigger", "report", "result", "created"))
        .isEqualTo(created + 1);

    repository.cleanup(R1);
    double mismatch = counter("yris.sync.rejected", "reason", "episode-mismatch");
    u1.send(R1, report("tick", 2, "PLAYING", 0, 4131));
    awaitCounter(mismatch + 1, "yris.sync.rejected", "reason", "episode-mismatch");

    assertThat(field(R1, "status")).isEqualTo("PREPARING");
    assertThat(field(R1, "reportSeq")).isNull();
    assertThat(bus.sync(R1)).hasSize(1);
  }

  @Test
  @DisplayName("#96 isHost 뒤 sync-op 전에 A 상태가 빠지면 RESTORE_NEEDED → 방 찾기 1회로 되살린 뒤 다시 실행해 받아들인다")
  void restoreThenAccept() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    rooms.reset();
    repository.reset();
    AtomicBoolean dropped = new AtomicBoolean();
    rooms.afterIsHost =
        () -> {
          if (dropped.compareAndSet(false, true)) {
            dropRoomInfo(R1);
          }
        };

    u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
    awaitBroadcasts(R1, 1);

    assertThat(dropped).isTrue();
    assertThat(rooms.finds.get()).isEqualTo(1);
    assertThat(repository.opCalls("report")).isEqualTo(2);
    assertThat(field(R1, "status")).isEqualTo("PAUSED");
    assertThat(redis.hasKey(SyncRedisKeys.roomInfo(R1))).isTrue();
    assertNoErrors(u1);
  }

  @Test
  @DisplayName("보고 위치는 러닝타임으로 자르지 않는다(SPEC §5.6) — 4131에서 1,600,000 seek이면 위치 1,600,000, 회차 그대로")
  void positionNotClipped() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);

    u1.send(R1, report("seek", 11, "PLAYING", 1_600_000, 4131));
    awaitBroadcasts(R1, 1);

    assertThat(field(R1, "positionMs")).isEqualTo("1600000");
    assertThat(episodeId(R1)).isEqualTo(4131);
    assertThat(bus.sync(R1).getFirst().positionMs()).isCloseTo(1_600_000L, within(TOLERANCE));
  }

  @Test
  @DisplayName("FDH-376 #7·#9 seek 보고의 skip — 그 방송에만 싣고 Redis에 남기지 않으며 REST는 null")
  void skipOnlyOnItsBroadcast() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);

    u1.send(
        R1,
        report("seek", 11, "PLAYING", 90_000, 4131)
            .replace("\"cause\":\"seek\"", "\"cause\":\"seek\",\"skip\":\"intro\""));
    awaitBroadcasts(R1, 1);

    assertThat(bus.sync(R1).getFirst().skip()).isEqualTo("intro");
    assertThat(state(R1)).doesNotContainKey("skip");
    JsonNode rest = JSON.readTree(getSync(R1, U1).body());
    assertThat(rest.get("cause").asString()).isEqualTo("seek");
    assertThat(rest.get("skip").isNull()).isTrue();

    u1.send(R1, report("pause", 12, "PAUSED", 91_000, 4131));
    awaitBroadcasts(R1, 2);

    assertThat(bus.sync(R1).get(1).skip()).isNull();
    assertNoErrors(u1);
  }
}
