package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.within;

import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.sync.repository.SyncRedisKeys;
import com.yris.cowatch.sync.repository.SyncTimerKind;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.JsonNode;

/** 초기화·상태 제공(SPEC §2 「초기화」·「상태 제공」). 표시 이름의 {@code #n}은 SPEC §4 케이스 번호다. */
class SyncInitIntegrationTest extends SyncIntegrationTestSupport {

  @Autowired SyncStateProvider provider;

  @Test
  @DisplayName("#1 방 생성 — 0:00 준비중·두 버전 = M·n 30000·신호 0, 보고 칸 없음, 침묵 M + 60,000 하나, 방송 0")
  void roomCreated() throws Exception {
    String room = createRoom(U3, 17, 4127, 4138);

    Map<Object, Object> state = state(room);
    long m = Long.parseLong(state.get("syncVersion").toString());
    assertThat(JSON.readTree(state.get("episode").toString()))
        .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4127,\"season\":2,\"episode\":1}"));
    assertThat(state)
        .containsEntry("status", "PREPARING")
        .containsEntry("positionMs", "0")
        .containsEntry("completed", "0")
        .containsEntry("final", "0")
        .containsEntry("runtimeMs", "1560000")
        .containsEntry("netflixVideoId", "81004127")
        .containsEntry("referenceAt", Long.toString(m))
        .containsEntry("changeVersion", Long.toString(m))
        .containsEntry("reportIntervalMs", "30000")
        .containsEntry("hostReporting", "0")
        .doesNotContainKeys(
            "lastCause", "reportHostVersion", "reportSeq", "fastReportsLeft", "lastBroadcastAt");
    assertThat(redis.opsForZSet().range(SyncRedisKeys.TIMERS, 0, -1))
        .containsExactly(SyncTimerKind.SILENCE.member(room));
    assertThat(silence(room)).isEqualTo(m + 60_000);
    assertThat(bus.sync(room)).isEmpty();
  }

  @Test
  @DisplayName("#2 생성 응답 sync는 null(사건 전에 조립) / 이어 스냅샷 sync는 4127 0:00 playing false인 여섯 칸")
  void snapshotAfterCreation() throws Exception {
    HttpResponse<String> created = createRoomResponse(U3, 17, 4127, 4138);
    String room = JSON.readTree(created.body()).get("roomId").asString();

    JsonNode sync = JSON.readTree(get("/v1/rooms/" + room, U3).body()).get("sync");

    assertThat(JSON.readTree(created.body()).get("sync").isNull()).isTrue();
    assertThat(sync.isNull()).isFalse();
    assertThat(new ArrayList<>(sync.propertyNames())).containsExactlyElementsOf(SYNC_STATE_FIELDS);
    assertThat(sync.get("episode").get("cowatchEpisodeId").asLong()).isEqualTo(4127);
    assertThat(sync.get("playing").asBoolean()).isFalse();
    assertThat(sync.get("positionMs").asLong()).isZero();
  }

  @Test
  @DisplayName(
      "#4 생성 사건의 작품 조회가 실패하면 발행자에 예외 없음·WARN 1줄·init{room-created, failed} +1·키 0, 이어 조회가 만든다")
  void listenerFailure() throws Exception {
    RoomSnapshot r1 = rooms.delegate.find(R1).orElseThrow();
    double before = counter("yris.sync.init", "trigger", "room-created", "result", "failed");
    catalog.failure = new DataAccessResourceFailureException("catalog down");

    try (CapturedLogs logs = CapturedLogs.root()) {
      assertThatCode(() -> publisher.publishEvent(new RoomCreated(r1, Instant.now(), false)))
          .doesNotThrowAnyException();

      assertThat(syncLogs(logs, "WARN")).hasSize(1);
      assertThat(syncLogs(logs, "WARN").getFirst().message()).isEqualTo("sync.unavailable");
    }
    assertThat(counter("yris.sync.init", "trigger", "room-created", "result", "failed"))
        .isEqualTo(before + 1);
    assertThat(syncKeys(R1)).isZero();

    catalog.failure = null;
    HttpResponse<String> response = getSync(R1, U2);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(syncKeys(R1)).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "#5 Redis 유실 뒤 조회 — 200 4127 0:00 준비중, cause·reportSeq null, 신호 false, 침묵 예약, init{rest, created} +1")
  void restAfterLoss() throws Exception {
    rooms.delegate.find(R1);
    double before = counter("yris.sync.init", "trigger", "rest", "result", "created");

    HttpResponse<String> response = getSync(R1, U2);

    JsonNode body = JSON.readTree(response.body());
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body.get("episode").get("cowatchEpisodeId").asLong()).isEqualTo(4127);
    assertThat(body.get("status").asString()).isEqualTo("PREPARING");
    assertThat(body.get("positionMs").asLong()).isZero();
    assertThat(body.get("cause").isNull()).isTrue();
    assertThat(body.get("hostReporting").asBoolean()).isFalse();
    assertThat(body.get("reportSeq").isNull()).isTrue();
    assertThat(silence(R1)).isNotNull();
    assertThat(counter("yris.sync.init", "trigger", "rest", "result", "created"))
        .isEqualTo(before + 1);
  }

  @Test
  @DisplayName("#7 재귀 없음 — A·B 키가 모두 없어도 조회 200, 방 찾기 1회, 그 안의 current()는 empty·키 생성 0")
  void noRecursion() throws Exception {
    List<Optional<RoomSnapshot>> found = new ArrayList<>();
    AtomicBoolean keyDuringFind = new AtomicBoolean();
    rooms.afterFind =
        snapshot -> {
          found.add(snapshot);
          keyDuringFind.set(Boolean.TRUE.equals(redis.hasKey(SyncRedisKeys.state(R1))));
        };

    HttpResponse<String> response = getSync(R1, U2);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(rooms.finds.get()).isEqualTo(1);
    assertThat(found).hasSize(1);
    assertThat(found.getFirst()).isPresent();
    assertThat(found.getFirst().get().sync()).isNull();
    assertThat(keyDuringFind).isFalse();
  }

  @Test
  @DisplayName(
      "#10 시작 회차 링크 없음(Rc) — ott MISSING, 종료 회차 아님, hash 러닝타임 1,440,000, REST runtimeMs null(방을 만든 뒤 시작 회차"
          + " 링크를 뺌 — 방 만들기는 시작 회차 링크를 본다, SD-24)")
  void startWithoutLink() throws Exception {
    String rc = createRoom(U3, 23, 2301, 2303);
    catalog.a2Missing = Set.of(2301L);
    redis.delete(SyncRedisKeys.state(rc));
    redis.opsForZSet().remove(SyncRedisKeys.TIMERS, rc + ":silence");

    JsonNode body = JSON.readTree(getSync(rc, U3).body());

    assertThat(body.get("ott"))
        .isEqualTo(
            JSON.readTree(
                "{\"provider\":\"NETFLIX\",\"videoId\":null,\"url\":null,\"urlStatus\":\"MISSING\"}"));
    assertThat(body.get("finalEpisode").asBoolean()).isFalse();
    assertThat(body.get("runtimeMs").isNull()).isTrue();
    assertThat(field(rc, "runtimeMs")).isEqualTo("1440000");
    assertThat(field(rc, "status")).isEqualTo("PREPARING");
  }

  @Test
  @DisplayName(
      "#11 초기화 때 작품 조회가 빈 값 — episode {4127, null, null}, ott MISSING, runtimeMs null, finalEpisode true")
  void titleRemoved() throws Exception {
    catalog.empty = Set.of(17L);

    JsonNode body = JSON.readTree(getSync(R1, U2).body());

    assertThat(body.get("episode"))
        .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4127,\"season\":null,\"episode\":null}"));
    assertThat(body.get("ott").get("urlStatus").asString()).isEqualTo("MISSING");
    assertThat(body.get("runtimeMs").isNull()).isTrue();
    assertThat(body.get("finalEpisode").asBoolean()).isTrue();
  }

  @Test
  @DisplayName("#105 생성 사건 초기화는 발행 스레드(생성 요청)에서 끝나고, 방 끝 정리는 sync-host-changed 실행기에서 한다")
  void lifecycleEventThreads() throws Exception {
    String room = createRoom(U3, 17, 4127, 4138);

    assertThat(catalog.threads).isNotEmpty().allMatch(name -> name.startsWith("http-nio-"));
    assertThat(syncKeys(room)).isEqualTo(2);

    publisher.publishEvent(new RoomEnded(room, "RESET", Instant.now()));

    awaitUntil(Duration.ofSeconds(5), () -> syncKeys(room) == 0);
    assertThat(repository.cleanupThreads()).containsExactly(SyncLifecycleListener.THREAD_NAME);
  }

  @Test
  @DisplayName("#15 current()는 읽기만 — 상태 없음 empty·키 그대로 / 있음 여섯 칸 / 있음·A 상태 없음도 여섯 칸(A 키를 읽지 않음)")
  void currentReadsOnly() throws Exception {
    rooms.delegate.find(R1);
    Set<String> before = redis.keys("*");

    assertThat(provider.current(R1)).isEmpty();
    assertThat(redis.keys("*")).isEqualTo(before);

    ensureState(R1, U2);
    assertThat(provider.current(R1))
        .get()
        .satisfies(
            s -> {
              assertThat(s.playing()).isFalse();
              assertThat(s.episode().cowatchEpisodeId()).isEqualTo(4127);
              assertThat(s.positionMs()).isZero();
              assertThat(s.referenceAt().toEpochMilli()).isCloseTo(now(), within(1_000L));
            });

    SyncState withRoom = provider.current(R1).orElseThrow();
    dropRoomInfo(R1);
    Set<String> withoutInfo = redis.keys("*");
    assertThat(provider.current(R1))
        .get()
        .satisfies(
            s -> {
              assertThat(s.episode()).isEqualTo(withRoom.episode());
              assertThat(s.syncVersion()).isEqualTo(withRoom.syncVersion());
            });
    assertThat(redis.keys("*")).isEqualTo(withoutInfo);
  }

  @Test
  @DisplayName(
      "#121 복구 요약 회차 — R1 B 상태 4131에서 A 방 키만 지우면(RDS LIVE) 단건 조회의 A 복구가 부른 current() = 4131, 로비 요약 nowEpisode 4131")
  void restoreTakesSyncEpisode() throws Exception {
    ensureState(R1, U2);
    onEpisode(R1, 4131);
    redis.delete(redis.keys("cowatch:room:*"));
    assertThat(redis.hasKey(SyncRedisKeys.roomInfo(R1))).isFalse();

    HttpResponse<String> room = get("/v1/rooms/" + R1, U1);

    assertThat(room.statusCode()).isEqualTo(200);
    assertThat(JSON.readTree(room.body()).get("sync").get("episode"))
        .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4131,\"season\":2,\"episode\":5}"));
    JsonNode lobby = JSON.readTree(get("/v1/visitors/rooms", null).body());
    JsonNode summary = null;
    for (JsonNode item : lobby.get("items")) {
      if (item.get("roomId").asString().equals(R1)) {
        summary = item;
      }
    }
    assertThat(summary).as("R1 로비 요약").isNotNull();
    assertThat(summary.get("nowEpisode").get("cowatchEpisodeId").asLong()).isEqualTo(4131);
  }

  @Test
  @DisplayName("상태 제공 — 이 테스트들의 SyncStateProvider는 SyncTestBeans가 @Primary로 올린 Redis 구현이다(SD-18)")
  void redisProviderIsPrimary() {
    assertThat(provider).isInstanceOf(RedisSyncStateProvider.class);
  }

  @Test
  @DisplayName(
      "#110 새 방 스냅샷 sync = 시작 회차 0:00 playing false, 칸은 계약 6-2 여섯이고 값은 같은 상태 REST 본문의 같은 칸")
  void snapshotShapeMatchesRest() throws Exception {
    String room = createRoom(U3, 17, 4127, 4138);

    JsonNode snapshot = JSON.readTree(get("/v1/rooms/" + room, U3).body()).get("sync");
    JsonNode rest = JSON.readTree(getSync(room, U3).body());

    assertThat(new ArrayList<>(snapshot.propertyNames()))
        .containsExactlyElementsOf(SYNC_STATE_FIELDS);
    for (String name : List.of("episode", "playing", "positionMs", "syncVersion", "ott")) {
      assertThat(snapshot.get(name)).as(name).isEqualTo(rest.get(name));
    }
    // 준비중이라 위치가 시각과 무관하다. 스냅샷 referenceAt은 Instant 직렬화라 밀리초 자릿수만 다를 수 있다(SPEC §3.3).
    assertThat(Instant.parse(snapshot.get("referenceAt").asString()))
        .isBetween(
            Instant.parse(rest.get("referenceAt").asString()).minusSeconds(5),
            Instant.parse(rest.get("referenceAt").asString()));
    assertThat(snapshot.get("playing").asBoolean()).isFalse();
    assertThat(snapshot.get("positionMs").asLong()).isZero();
  }

  /** 방 스냅샷 {@code sync}의 칸 — 공유 타입 {@code SyncState} 여섯(계약 6-2, SD-17). */
  static final List<String> SYNC_STATE_FIELDS =
      List.of("episode", "playing", "positionMs", "referenceAt", "syncVersion", "ott");

  static List<CapturedLogs.Event> syncLogs(CapturedLogs logs, String level) {
    return logs.events().stream()
        .filter(e -> e.loggerName().equals("com.yris.cowatch.sync"))
        .filter(e -> e.level().equals(level))
        .toList();
  }
}
