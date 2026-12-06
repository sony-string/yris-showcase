package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.yris.cowatch.TestcontainersConfiguration;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * 조회 REST {@code GET /v1/rooms/{roomId}/sync}(SPEC §2 「조회 REST」). 표시 이름의 {@code #n}은 SPEC §4 케이스
 * 번호다.
 */
class SyncQueryIntegrationTest extends SyncIntegrationTestSupport {

  static final List<String> FIELDS =
      List.of(
          "episode",
          "status",
          "playing",
          "positionMs",
          "referenceAt",
          "syncVersion",
          "changeVersion",
          "reportSeq",
          "reportIntervalMs",
          "hostReporting",
          "hostGraceMs",
          "completed",
          "finalEpisode",
          "ott",
          "cause",
          "skip",
          "autoPlayInMs",
          "autoPlayArmed",
          "runtimeMs",
          "requestId");

  @Test
  @DisplayName(
      "#12 재생 중 — 위치 727,000(응답 순간), cause play, changeVersion C, 순번 10, n 5000, 유예 60000, 중립 넷, skip null, 칸 20개")
  void playing() throws Exception {
    ensureState(R1, U2);
    long n = now();
    playing(R1, 724_000, n - 3_000);
    reportState(R1);
    hset(R1, "lastCause", "play", "changeVersion", "1791374400123");

    HttpResponse<String> response = getSync(R1, U2);

    JsonNode body = JSON.readTree(response.body());
    long referenceAt = Instant.parse(body.get("referenceAt").asString()).toEpochMilli();
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(new ArrayList<>(body.propertyNames())).containsExactlyElementsOf(FIELDS);
    assertThat(body.get("positionMs").asLong())
        .isCloseTo(724_000 + (referenceAt - (n - 3_000)), within(1L));
    assertThat(body.get("positionMs").asLong()).isCloseTo(727_000L, within(TOLERANCE));
    assertThat(referenceAt).isCloseTo(n, within(TOLERANCE));
    assertThat(body.get("referenceAt").asString()).matches(".*\\.\\d{3}Z");
    assertThat(body.get("playing").asBoolean()).isTrue();
    assertThat(body.get("cause").asString()).isEqualTo("play");
    assertThat(body.get("skip").isNull()).isTrue();
    assertThat(body.get("changeVersion").asLong()).isEqualTo(1_791_374_400_123L);
    assertThat(body.get("reportSeq").asLong()).isEqualTo(10);
    assertThat(body.get("reportIntervalMs").asLong()).isEqualTo(5_000);
    assertThat(body.get("hostReporting").asBoolean()).isTrue();
    assertThat(body.get("hostGraceMs").asLong()).isEqualTo(60_000);
    assertThat(body.get("autoPlayInMs").isNull()).isTrue();
    assertThat(body.get("autoPlayArmed").asBoolean()).isFalse();
    assertThat(body.get("runtimeMs").isNull()).isTrue();
    assertThat(body.get("requestId").isNull()).isTrue();
  }

  @Test
  @DisplayName(
      "#13 거절 — U4 403 kicked / 비참여 403 not-a-member / 끝난 방 409 room-ended / 없는 방 404 / 토큰 없음 401, 키 변화 없음")
  void rejections() throws Exception {
    long before = redis.keys("cowatch:sync:*").size();

    assertProblem(getSync(R1, U4), 403, "kicked");
    assertProblem(getSync(R1, OUTSIDER), 403, "not-a-member");
    assertProblem(getSync(R3, U1), 409, "room-ended");
    assertProblem(getSync("r_0000000000007000800000000000ffff", U1), 404, "room-not-found");
    assertProblem(getSync(R1, null), 401, "unauthenticated");

    assertThat(redis.keys("cowatch:sync:*")).hasSize((int) before);
  }

  @Test
  @DisplayName("#14 Redis가 멈추면 1초 안에 503 sync-unavailable")
  void redisPaused() throws Exception {
    ensureState(R1, U2);
    TestcontainersConfiguration.pauseRedis();
    HttpResponse<String> response;
    long elapsed;
    try {
      long started = System.nanoTime();
      response = getSync(R1, U2);
      elapsed = (System.nanoTime() - started) / 1_000_000;
    } finally {
      TestcontainersConfiguration.unpauseRedis();
    }

    assertProblem(response, 503, "sync-unavailable");
    assertThat(elapsed).isLessThan(1_000);
  }

  @Test
  @DisplayName("#99 같은 상태의 방송 본문과 REST 본문은 칸 집합·이름·타입이 같다")
  void restMatchesBroadcast() throws Exception {
    ensureState(R1, U2);
    hset(R1, "hostReporting", "1", "reportHostVersion", "0", "reportSeq", "1");
    Client u1 = connect(U1, R1);

    u1.send(R1, report("play", 2, "PLAYING", 0, 4127));
    JsonNode broadcast = u1.nextSync().get("payload");
    JsonNode rest = JSON.readTree(getSync(R1, U2).body());

    assertThat(new ArrayList<>(broadcast.propertyNames())).containsExactlyElementsOf(FIELDS);
    assertThat(new ArrayList<>(rest.propertyNames())).containsExactlyElementsOf(FIELDS);
    for (String name : FIELDS) {
      assertThat(rest.get(name).getNodeType())
          .as(name)
          .isEqualTo(broadcast.get(name).getNodeType());
    }
    assertThat(rest.get("syncVersion").asLong()).isEqualTo(broadcast.get("syncVersion").asLong());
  }

  @Test
  @DisplayName(
      "#146 옛 hash — REST changeVersion = syncVersion·n 5000·신호 false·중립 넷, 이어 newhost를 받으면 옛 칸 다섯 삭제")
  void legacyHash() throws Exception {
    ensureState(R1, U2);
    playing(R1, 100_000, now() - 3_000);
    hdel(R1, "changeVersion", "reportIntervalMs", "hostReporting");
    hset(
        R1,
        "autoPlayArmed",
        "0",
        "autoPlayAt",
        Long.toString(now() + 5_000),
        "hostVideoId",
        "81004127",
        "hostVideoHostVersion",
        "0",
        "lastRequestId",
        "pLay0001",
        "lastCause",
        "play");
    String version = field(R1, "syncVersion");

    JsonNode body = JSON.readTree(getSync(R1, U2).body());

    assertThat(body.get("changeVersion").asLong()).isEqualTo(Long.parseLong(version));
    assertThat(body.get("reportIntervalMs").asLong()).isEqualTo(5_000);
    assertThat(body.get("hostReporting").asBoolean()).isFalse();
    assertThat(body.get("autoPlayInMs").isNull()).isTrue();
    assertThat(body.get("autoPlayArmed").asBoolean()).isFalse();
    assertThat(body.get("runtimeMs").isNull()).isTrue();
    assertThat(body.get("requestId").isNull()).isTrue();

    Client u1 = connect(U1, R1);
    u1.send(R1, report("newhost", 1, "PLAYING", 103_000, 4127));
    awaitUntil(Duration.ofSeconds(5), () -> bus.sync(R1).size() == 1);

    assertThat(state(R1))
        .doesNotContainKeys(
            "autoPlayArmed", "autoPlayAt", "hostVideoId", "hostVideoHostVersion", "lastRequestId")
        .containsEntry("hostReporting", "1");
  }

  static void assertProblem(HttpResponse<String> response, int status, String type) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
    assertThat(JSON.readTree(response.body()).get("type").asString()).isEqualTo(type);
  }
}
