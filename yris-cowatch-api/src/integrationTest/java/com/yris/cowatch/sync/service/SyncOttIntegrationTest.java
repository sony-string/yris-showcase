package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.OttRef;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.common.syncstate.EpisodeChanged;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.sync.repository.SyncRedisKeys;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * 방 OTT 기준 싱크 — 초기화·방장 보고 검사·다음 화·종료 회차 판정·싱크 조회. 표시 이름의 {@code FDH-409 케이스 n}은 {@code
 * yris-docs/story/fdh-409-같이보기-tving-지원/fdh-410-tving-계약-db/spec.md} §4 케이스 표 번호다.
 *
 * <p>작품 조회는 {@link SyncTestBeans.TestCatalog} — A1 넷플릭스 영상은 {@code "8100"} + 회차 ID(1,560초), TVING
 * 영상은 {@code E} + 3,278,305 + 화 9자리(1,446초)다. 방 P는 U3이 TVING으로, 방 Q는 U4가 provider 없이 A1 4127~4130으로
 * 연 공개방이다.
 */
class SyncOttIntegrationTest extends SyncIntegrationTestSupport {

  static final String TVING = "\"TVING\"";

  String roomP() throws Exception {
    return createRoom(U3, 17, 4127, 4130, TVING);
  }

  String roomQ() throws Exception {
    return createRoom(U4, 17, 4127, 4130, null);
  }

  /** TVING 방의 지금 회차를 A1의 그 회차로 바꾼다(번호 = ID − 4126, 영상은 새 칸만). */
  void onTvingEpisode(String roomId, long id) {
    hset(
        roomId,
        "episode",
        "{\"cowatchEpisodeId\":%d,\"season\":2,\"episode\":%d}".formatted(id, id - 4126),
        "videoId",
        SyncTestBeans.TestCatalog.tvingVideoId((int) (id - 4126)),
        "runtimeMs",
        "1446000");
  }

  void awaitCounter(double expected, String name, String... tags) {
    awaitUntil(Duration.ofSeconds(5), () -> counter(name, tags) >= expected);
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 28·44 — 방 P 싱크 상태는 provider TVING·videoId E003278306·netflixVideoId 없음·runtimeMs 1,446,000이고 조회"
          + " ott는 {TVING, E003278306, TVING 주소, OK}다")
  void initTvingRoom() throws Exception {
    String p = roomP();

    assertThat(state(p))
        .containsEntry("provider", "TVING")
        .containsEntry("videoId", "E003278306")
        .containsEntry("runtimeMs", "1446000")
        .doesNotContainKey("netflixVideoId");
    JsonNode room = JSON.readTree(get("/v1/rooms/" + p, U3).body());
    assertThat(room.get("provider").asString()).isEqualTo("TVING");
    assertThat(room.get("sync").get("ott"))
        .isEqualTo(
            JSON.readTree(
                "{\"provider\":\"TVING\",\"videoId\":\"E003278306\","
                    + "\"url\":\"https://www.tving.com/player/E003278306\",\"urlStatus\":\"OK\"}"));
  }

  @Test
  @DisplayName(
      "#66 — 쿠팡플레이 방 싱크 상태는 provider COUPANG_PLAY·videoId 1화 UUID·netflixVideoId 없음·runtimeMs 1,440,000이고 조회 ott는"
          + " {COUPANG_PLAY, UUID, /play/<UUID>/episode, OK}다. 방장의 COUPANG_PLAY play 보고를 받고 방송 ott도 같다")
  void coupangPlayRoom() throws Exception {
    String room = createRoom(U3, 17, 4127, 4130, "\"COUPANG_PLAY\"");
    String first = StubFixtures.a1CoupangPlayVideoId(1);
    OttRef ott =
        new OttRef(
            "COUPANG_PLAY", first, "https://www.coupangplay.com/play/" + first + "/episode", "OK");

    assertThat(state(room))
        .containsEntry("provider", "COUPANG_PLAY")
        .containsEntry("videoId", first)
        .containsEntry("runtimeMs", "1440000")
        .doesNotContainKey("netflixVideoId");
    assertThat(JSON.readTree(get("/v1/rooms/" + room, U3).body()).get("sync").get("ott"))
        .isEqualTo(
            JSON.readTree(
                "{\"provider\":\"COUPANG_PLAY\",\"videoId\":\"%s\",\"url\":\"%s\",\"urlStatus\":\"OK\"}"
                    .formatted(first, ott.url())));

    Client u3 = connect(U3, room);
    u3.send(room, ottReport("play", 1, "PLAYING", 1_000, 4127, "COUPANG_PLAY", first));
    awaitUntil(Duration.ofSeconds(5), () -> !bus.sync(room).isEmpty());

    assertThat(bus.sync(room).getFirst().ott()).isEqualTo(ott);
    assertThat(u3.errors).isEmpty();
  }

  @Test
  @DisplayName(
      "#66 — 쿠팡플레이 방 4127에서 episode·2화 UUID는 EPISODE, hash 회차 4128·videoId 2화 UUID·runtimeMs 1,440,000, 방송 ott는"
          + " 쿠팡플레이 2화다")
  void coupangPlayNextEpisode() throws Exception {
    String room = createRoom(U3, 17, 4127, 4130, "\"COUPANG_PLAY\"");
    String second = StubFixtures.a1CoupangPlayVideoId(2);
    playing(room, 0, now() - 3_000);
    reportState(room);
    Client u3 = connect(U3, room);

    u3.send(room, ottReport("episode", 11, "PLAYING", 3_000, 4127, "COUPANG_PLAY", second));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(room).size() >= 2);

    assertThat(JSON.readTree(field(room, "episode")))
        .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4128,\"season\":2,\"episode\":2}"));
    assertThat(state(room))
        .containsEntry("videoId", second)
        .containsEntry("runtimeMs", "1440000")
        .containsEntry("provider", "COUPANG_PLAY")
        .doesNotContainKey("netflixVideoId");
    assertThat(bus.sync(room).getFirst().ott())
        .isEqualTo(
            new OttRef(
                "COUPANG_PLAY",
                second,
                "https://www.coupangplay.com/play/" + second + "/episode",
                "OK"));
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 27·45 — 방 Q 싱크 상태는 provider NETFLIX·videoId와 netflixVideoId가 같은 값·runtimeMs 1,560,000이고 ott는 지금과"
          + " 같다")
  void initNetflixRoom() throws Exception {
    String q = roomQ();

    assertThat(state(q))
        .containsEntry("provider", "NETFLIX")
        .containsEntry("videoId", "81004127")
        .containsEntry("netflixVideoId", "81004127")
        .containsEntry("runtimeMs", "1560000");
    assertThat(JSON.readTree(getSync(q, U4).body()).get("ott"))
        .isEqualTo(
            JSON.readTree(
                "{\"provider\":\"NETFLIX\",\"videoId\":\"81004127\","
                    + "\"url\":\"https://www.netflix.com/watch/81004127\",\"urlStatus\":\"OK\"}"));
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 46·47 — 방 Q 방장의 옛 모양(netflixVideoId만) seek와 새 모양(NETFLIX·videoId·netflixVideoId) 보고를 받고 방송 ott는"
          + " 넷플릭스다")
  void netflixReports() throws Exception {
    String q = roomQ();
    Client u4 = connect(U4, q);

    u4.send(q, report("seek", 1, 0, "PLAYING", 60_000, 4127, "81004127"));
    awaitUntil(Duration.ofSeconds(5), () -> bus.sync(q).size() >= 1);
    u4.send(
        q,
        ottReport("pause", 2, "PAUSED", 61_000, 4127, "NETFLIX", "81004127")
            .replace("}", ",\"netflixVideoId\":\"81004127\"}"));
    awaitUntil(Duration.ofSeconds(5), () -> bus.sync(q).size() >= 2);

    assertThat(bus.sync(q)).extracting(SyncWireState::cause).containsExactly("seek", "pause");
    assertThat(bus.sync(q))
        .extracting(SyncWireState::ott)
        .containsOnly(
            new OttRef("NETFLIX", "81004127", "https://www.netflix.com/watch/81004127", "OK"));
    assertThat(u4.errors).isEmpty();
  }

  @Test
  @DisplayName("FDH-409 케이스 48 — 방 P 방장의 TVING·E003278306 play 보고를 받고 방송 ott.provider는 TVING이다")
  void tvingReport() throws Exception {
    String p = roomP();
    Client u3 = connect(U3, p);

    u3.send(p, ottReport("play", 1, "PLAYING", 1_000, 4127, "TVING", "E003278306"));
    awaitUntil(Duration.ofSeconds(5), () -> !bus.sync(p).isEmpty());

    SyncWireState sent = bus.sync(p).getFirst();
    assertThat(sent.cause()).isEqualTo("play");
    assertThat(sent.ott())
        .isEqualTo(
            new OttRef("TVING", "E003278306", "https://www.tving.com/player/E003278306", "OK"));
    assertThat(field(p, "status")).isEqualTo("PLAYING");
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 49 — 방 P에 옛 모양 81004127과 NETFLIX·81004127 보고는 둘 다 provider-mismatch로 버리고 상태·버전 그대로, 지표 +2,"
          + " 오류 큐 없음")
  void dropsOtherProvider() throws Exception {
    String p = roomP();
    Client u3 = connect(U3, p);
    Map<Object, Object> before = state(p);
    double dropped = counter("yris.sync.rejected", "reason", "provider-mismatch");

    u3.send(p, report("play", 1, 0, "PLAYING", 1_000, 4127, "81004127"));
    u3.send(p, ottReport("play", 2, "PLAYING", 1_000, 4127, "NETFLIX", "81004127"));
    awaitCounter(dropped + 2, "yris.sync.rejected", "reason", "provider-mismatch");
    Thread.sleep(QUIET.toMillis());

    assertThat(counter("yris.sync.rejected", "reason", "provider-mismatch")).isEqualTo(dropped + 2);
    assertThat(state(p)).isEqualTo(before);
    assertThat(bus.sync(p)).isEmpty();
    assertThat(u3.errors).isEmpty();
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 53 — 방 P 4127에서 episode·E003278307은 EPISODE, hash 회차 4128·videoId E003278307·netflixVideoId 없음·"
          + "runtimeMs 1,446,000, 방송 ott는 TVING 2화다")
  void tvingNextEpisode() throws Exception {
    String p = roomP();
    playing(p, 0, now() - 3_000);
    reportState(p);
    Client u3 = connect(U3, p);

    u3.send(p, ottReport("episode", 11, "PLAYING", 3_000, 4127, "TVING", "E003278307"));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(p).size() >= 2);

    assertThat(JSON.readTree(field(p, "episode")))
        .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4128,\"season\":2,\"episode\":2}"));
    assertThat(state(p))
        .containsEntry("videoId", "E003278307")
        .containsEntry("runtimeMs", "1446000")
        .containsEntry("provider", "TVING")
        .doesNotContainKey("netflixVideoId");
    assertThat(bus.sync(p).getFirst().ott())
        .isEqualTo(
            new OttRef("TVING", "E003278307", "https://www.tving.com/player/E003278307", "OK"));
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 54·55 — 방 P 4127에서 episode·E003278309는 not-next-episode, 옛 모양 episode·81004128은 스크립트 전에"
          + " provider-mismatch다")
  void tvingWrongNextEpisode() throws Exception {
    String p = roomP();
    playing(p, 0, now() - 3_000);
    reportState(p);
    Client u3 = connect(U3, p);
    Map<Object, Object> before = state(p);
    double notNext = counter("yris.sync.rejected", "reason", "not-next-episode");
    double mismatch = counter("yris.sync.rejected", "reason", "provider-mismatch");
    repository.reset();

    u3.send(p, ottReport("episode", 11, "PLAYING", 3_000, 4127, "TVING", "E003278309"));
    awaitCounter(notNext + 1, "yris.sync.rejected", "reason", "not-next-episode");
    u3.send(p, report("episode", 12, 0, "PLAYING", 3_000, 4127, "81004128"));
    awaitCounter(mismatch + 1, "yris.sync.rejected", "reason", "provider-mismatch");
    Thread.sleep(QUIET.toMillis());

    assertThat(repository.opCalls("report")).as("둘 다 sync-op 전에 버림").isZero();
    assertThat(state(p)).isEqualTo(before);
    assertThat(events.events(p)).isEmpty();
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 56 — A1-T5에서 TVING 방 4130 episode·E003278311은 4132로 넘어가고 완료는 4130 → 4131, 넷플릭스 방 4130"
          + " episode·81004131은 4131로 넘어간다")
  void skipsByRoomProvider() throws Exception {
    catalog.a1TvingMissing = Set.of(4131L);
    String p = createRoom(U3, 17, 4127, 4138, TVING);
    onTvingEpisode(p, 4130);
    playing(p, 0, now() - 3_000);
    reportState(p);
    String q = createRoom(U4, 17, 4127, 4138, null);
    onEpisode(q, 4130);
    playing(q, 0, now() - 3_000);
    reportState(q);
    Client u3 = connect(U3, p);
    Client u4 = connect(U4, q);

    u3.send(p, ottReport("episode", 11, "PLAYING", 3_000, 4130, "TVING", "E003278311"));
    u4.send(q, report("episode", 11, 0, "PLAYING", 3_000, 4130, "81004131"));
    awaitUntil(
        Duration.ofSeconds(5), () -> events.events(p).size() >= 3 && events.events(q).size() >= 2);

    assertThat(episodeId(p)).isEqualTo(4132);
    assertThat(field(p, "videoId")).isEqualTo("E003278311");
    assertThat(events.events(p))
        .filteredOn(EpisodeCompleted.class::isInstance)
        .extracting(e -> ((EpisodeCompleted) e).episode())
        .containsExactly(new EpisodeRef(4130, 2, 4), new EpisodeRef(4131, 2, 5));
    assertThat(events.events(p))
        .filteredOn(EpisodeChanged.class::isInstance)
        .extracting(e -> ((EpisodeChanged) e).episode())
        .containsExactly(new EpisodeRef(4132, 2, 6));
    assertThat(episodeId(q)).isEqualTo(4131);
    assertThat(field(q, "videoId")).isEqualTo("81004131");
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 57 — 방 Q 4127에서 옛 모양 episode·81004128은 EPISODE이고 hash videoId·netflixVideoId 둘 다 81004128이다")
  void netflixNextEpisode() throws Exception {
    String q = roomQ();
    playing(q, 0, now() - 3_000);
    reportState(q);
    Client u4 = connect(U4, q);

    u4.send(q, report("episode", 11, 0, "PLAYING", 3_000, 4127, "81004128"));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(q).size() >= 2);

    assertThat(episodeId(q)).isEqualTo(4128);
    assertThat(state(q))
        .containsEntry("videoId", "81004128")
        .containsEntry("netflixVideoId", "81004128");
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 58·59 — 한 화 방 4127~4127의 종료 판정 길이는 방 OTT 링크 길이: TVING 1,445,999 OK·1,446,000 COMPLETED,"
          + " 넷플릭스 1,559,999 OK·1,560,000 COMPLETED")
  void completesByProviderRuntime() throws Exception {
    String tving = createRoom(U3, 17, 4127, 4127, TVING);
    String netflix = createRoom(U4, 17, 4127, 4127, null);
    for (String room : List.of(tving, netflix)) {
      playing(room, 0, now() - 3_000);
      reportState(room);
    }
    Client u3 = connect(U3, tving);
    Client u4 = connect(U4, netflix);

    u3.send(tving, ottReport("tick", 11, "PLAYING", 1_445_999, 4127, "TVING", "E003278306"));
    u4.send(netflix, report("tick", 11, "PLAYING", 1_559_999, 4127));
    awaitUntil(
        Duration.ofSeconds(5),
        () ->
            "1445999".equals(field(tving, "positionMs"))
                && "1559999".equals(field(netflix, "positionMs")));
    assertThat(field(tving, "completed")).isEqualTo("0");
    assertThat(field(netflix, "completed")).isEqualTo("0");

    u3.send(tving, ottReport("tick", 12, "PLAYING", 1_446_000, 4127, "TVING", "E003278306"));
    u4.send(netflix, report("tick", 12, "PLAYING", 1_560_000, 4127));
    awaitUntil(
        Duration.ofSeconds(5),
        () -> !events.events(tving).isEmpty() && !events.events(netflix).isEmpty());

    assertThat(events.events(tving))
        .singleElement()
        .isInstanceOfSatisfying(
            EpisodeCompleted.class,
            c -> assertThat(c.episode()).isEqualTo(new EpisodeRef(4127, 2, 1)));
    assertThat(events.events(netflix)).singleElement().isInstanceOf(EpisodeCompleted.class);
    assertThat(bus.sync(tving).getLast().completed()).isTrue();
    assertThat(bus.sync(netflix).getLast().completed()).isTrue();
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 62 — 방 P 1화 TVING 링크가 빠진 뒤 싱크 상태를 지우고 조회하면 ott는 {TVING, null, null, MISSING}이다")
  void missingTvingLink() throws Exception {
    String p = roomP();
    catalog.a1TvingMissing = Set.of(4127L);
    redis.delete(SyncRedisKeys.state(p));
    redis.opsForZSet().remove(SyncRedisKeys.TIMERS, p + ":silence");

    HttpResponse<String> response = getSync(p, U3);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(JSON.readTree(response.body()).get("ott"))
        .isEqualTo(
            JSON.readTree(
                "{\"provider\":\"TVING\",\"videoId\":null,\"url\":null,\"urlStatus\":\"MISSING\"}"));
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 40 — 방 P 뒤 Redis를 비우고 조회하면 방 상태 hash·요약이 방 행의 TVING으로 되살고 싱크도 TVING으로 다시 만든다")
  void restoresAfterFlush() throws Exception {
    String p = roomP();
    flushRedis();

    JsonNode room = JSON.readTree(get("/v1/rooms/" + p, U3).body());
    JsonNode sync = JSON.readTree(getSync(p, U3).body());

    assertThat(room.get("provider").asString()).isEqualTo("TVING");
    assertThat(redis.opsForHash().get(SyncRedisKeys.roomInfo(p), "provider")).isEqualTo("TVING");
    assertThat(
            JSON.readTree(redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", p))
                .get("provider")
                .asString())
        .isEqualTo("TVING");
    assertThat(sync.get("ott").get("provider").asString()).isEqualTo("TVING");
    assertThat(field(p, "provider")).isEqualTo("TVING");
  }
}
