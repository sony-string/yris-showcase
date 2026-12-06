package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.OttRef;
import com.yris.cowatch.common.syncstate.SyncState;
import java.lang.reflect.RecordComponent;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@code sync.state} 본문 모양(SPEC §3.2). 표시 이름의 {@code #n}은 SPEC §4 케이스 번호다. */
class SyncWireStateTest {

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final long NOW = 1_790_769_600_000L;
  static final long GRACE = 60_000;

  /** #20 방송 직후의 상태 — 4131 멈춤 724,000. */
  static StoredSyncState paused(String netflixVideoId) {
    return new StoredSyncState(
        17,
        4138,
        new EpisodeRef(4131, 2, 5),
        1_560_000L,
        OttProvider.NETFLIX,
        netflixVideoId,
        false,
        "PAUSED",
        724_000,
        NOW - 5_000,
        false,
        1_790_769_600_123L,
        1_790_769_600_123L,
        "pause",
        0L,
        11L,
        30_000,
        0,
        true,
        NOW - 5_000);
  }

  @Test
  @DisplayName(
      "#98 칸 20개 이름·순서·타입 — referenceAt .000Z, 버전 둘 숫자, 중립 넷 null·false, hostGraceMs 60000, watch 주소")
  void wireShape() {
    SyncWireState wire = SyncWireState.of(paused("81004131"), NOW, "pause", GRACE);

    JsonNode node = JSON.valueToTree(wire);

    List<String> names = new ArrayList<>(node.propertyNames());
    assertThat(names)
        .containsExactly(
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
    assertThat(node.get("episode"))
        .hasToString("{\"cowatchEpisodeId\":4131,\"season\":2,\"episode\":5}");
    assertThat(node.get("status").asString()).isEqualTo("PAUSED");
    assertThat(node.get("playing").isBoolean()).isTrue();
    assertThat(node.get("playing").asBoolean()).isFalse();
    assertThat(node.get("positionMs").asLong()).isEqualTo(724_000);
    assertThat(node.get("referenceAt").asString()).isEqualTo("2026-09-30T12:00:00.000Z");
    assertThat(node.get("syncVersion").isNumber()).isTrue();
    assertThat(node.get("syncVersion").asLong()).isEqualTo(1_790_769_600_123L);
    assertThat(node.get("changeVersion").isNumber()).isTrue();
    assertThat(node.get("reportSeq").asLong()).isEqualTo(11);
    assertThat(node.get("reportIntervalMs").asLong()).isEqualTo(30_000);
    assertThat(node.get("hostReporting").asBoolean()).isTrue();
    assertThat(node.get("hostGraceMs").asLong()).isEqualTo(60_000);
    assertThat(node.get("completed").asBoolean()).isFalse();
    assertThat(node.get("finalEpisode").asBoolean()).isFalse();
    assertThat(node.get("ott"))
        .hasToString(
            "{\"provider\":\"NETFLIX\",\"videoId\":\"81004131\","
                + "\"url\":\"https://www.netflix.com/watch/81004131\",\"urlStatus\":\"OK\"}");
    assertThat(node.get("cause").asString()).isEqualTo("pause");
    assertThat(node.get("skip").isNull()).isTrue();
    assertThat(node.get("autoPlayInMs").isNull()).isTrue();
    assertThat(node.get("autoPlayArmed").isBoolean()).isTrue();
    assertThat(node.get("autoPlayArmed").asBoolean()).isFalse();
    assertThat(node.get("runtimeMs").isNull()).isTrue();
    assertThat(node.get("requestId").isNull()).isTrue();
  }

  @Test
  @DisplayName("재생 중이면 위치에 경과를 더하고 러닝타임으로 자르지 않는다. 버퍼링·광고는 흐르지 않는다")
  void playingPosition() {
    StoredSyncState base = paused("81004131");
    StoredSyncState playing = withStatus(base, "PLAYING", 1_559_000, NOW - 3_000);

    SyncWireState wire = SyncWireState.of(playing, NOW + 7, null, GRACE);

    assertThat(wire.positionMs()).isEqualTo(1_562_007);
    assertThat(wire.playing()).isTrue();
    assertThat(wire.referenceAt()).isEqualTo("2026-09-30T12:00:00.007Z");
    for (String status : List.of("BUFFERING", "AD")) {
      SyncWireState still =
          SyncWireState.of(withStatus(base, status, 750_000, NOW - 3_000), NOW, null, GRACE);
      assertThat(still.positionMs()).as(status).isEqualTo(750_000);
      assertThat(still.playing()).as(status).isFalse();
    }
  }

  @Test
  @DisplayName("(리뷰 회귀) 재생 중 Redis 시각이 뒤로 가 경과가 음수여도 위치는 0 아래로 내리지 않는다 — 방송·REST·스냅샷 모두")
  void playingPositionNeverNegative() {
    StoredSyncState base = paused("81004131");
    StoredSyncState atStart = withStatus(base, "PLAYING", 0, NOW + 3);

    SyncWireState wire = SyncWireState.of(atStart, NOW, "play", GRACE);

    assertThat(atStart.positionAt(NOW)).isZero();
    assertThat(wire.positionMs()).isZero();
    assertThat(wire.toSyncState().positionMs()).isZero();
    assertThat(withStatus(base, "PLAYING", 1_000, NOW + 3).positionAt(NOW)).isEqualTo(997);
  }

  @Test
  @DisplayName(
      "(리뷰 회귀) 옛 hash의 lastCause가 바뀜 보고 원인이 아니면(배포 전 advance·host-changed 등) 바뀜 없음(null)으로 읽는다")
  void legacyLastCauseReadsAsNoChange() {
    SyncProperties.Interval intervals =
        new SyncProperties.Interval(
            Duration.ofSeconds(5),
            Duration.ofSeconds(30),
            Duration.ofSeconds(2),
            Duration.ofSeconds(10),
            3);
    for (String legacy :
        List.of(
            "advance", "autoplay", "autoplay-cancel", "host-video", "runtime", "host-changed")) {
      StoredSyncState state = StoredSyncState.parse(hash(legacy), JSON, intervals);

      assertThat(state.lastCause()).as(legacy).isNull();
      assertThat(SyncWireState.of(state, NOW, state.lastCause(), GRACE).cause())
          .as(legacy)
          .isNull();
    }
    for (String cause : List.of("play", "pause", "seek", "buffer", "ad", "episode", "newhost")) {
      assertThat(StoredSyncState.parse(hash(cause), JSON, intervals).lastCause())
          .as(cause)
          .isEqualTo(cause);
    }
    assertThat(StoredSyncState.parse(hash(null), JSON, intervals).lastCause()).isNull();
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 60 — Redis 읽기는 새 칸 먼저: provider 없음·netflixVideoId 81000203은 81000203, NETFLIX·videoId 81000202"
          + "·netflixVideoId 81000203은 81000202, TVING·videoId E003278307은 E003278307(TVING 주소)")
  void readsNewVideoFieldFirst() {
    SyncProperties.Interval intervals =
        new SyncProperties.Interval(
            Duration.ofSeconds(5),
            Duration.ofSeconds(30),
            Duration.ofSeconds(2),
            Duration.ofSeconds(10),
            3);
    Map<String, String> legacy = hash(null);
    legacy.put("netflixVideoId", "81000203");
    Map<String, String> netflix = hash(null);
    netflix.put("provider", "NETFLIX");
    netflix.put("videoId", "81000202");
    netflix.put("netflixVideoId", "81000203");
    Map<String, String> tving = hash(null);
    tving.put("provider", "TVING");
    tving.put("videoId", "E003278307");

    assertThat(
            SyncWireState.of(StoredSyncState.parse(legacy, JSON, intervals), NOW, null, GRACE)
                .ott())
        .isEqualTo(
            new OttRef("NETFLIX", "81000203", "https://www.netflix.com/watch/81000203", "OK"));
    assertThat(
            SyncWireState.of(StoredSyncState.parse(netflix, JSON, intervals), NOW, null, GRACE)
                .ott()
                .videoId())
        .isEqualTo("81000202");
    assertThat(
            SyncWireState.of(StoredSyncState.parse(tving, JSON, intervals), NOW, null, GRACE).ott())
        .isEqualTo(
            new OttRef("TVING", "E003278307", "https://www.tving.com/player/E003278307", "OK"));
  }

  @Test
  @DisplayName("FDH-409 케이스 62 단위 — TVING 방 링크 없는 회차의 ott는 {TVING, null, null, MISSING}")
  void missingTvingLink() {
    assertThat(SyncWireState.ott(OttProvider.TVING, null))
        .isEqualTo(new OttRef("TVING", null, null, "MISSING"));
  }

  /** 옛 초기화 모양 hash(새 칸 없음) — {@code lastCause}만 바꾼다. null이면 칸이 없다. */
  static Map<String, String> hash(String lastCause) {
    Map<String, String> hash = new HashMap<>();
    hash.put("cowatchTitleId", "17");
    hash.put("endCowatchEpisodeId", "4138");
    hash.put("episode", "{\"cowatchEpisodeId\":4131,\"season\":2,\"episode\":5}");
    hash.put("final", "0");
    hash.put("status", "PLAYING");
    hash.put("positionMs", "724000");
    hash.put("referenceAt", Long.toString(NOW - 3_000));
    hash.put("autoPlayArmed", "0");
    hash.put("completed", "0");
    hash.put("syncVersion", Long.toString(NOW - 3_000));
    if (lastCause != null) {
      hash.put("lastCause", lastCause);
    }
    return hash;
  }

  @Test
  @DisplayName("첫 보고 전·교체 뒤면 reportSeq는 null")
  void reportSeqNull() {
    StoredSyncState base = paused("81004131");
    StoredSyncState afterChange =
        new StoredSyncState(
            base.cowatchTitleId(),
            base.endCowatchEpisodeId(),
            base.episode(),
            base.runtimeMs(),
            base.provider(),
            base.videoId(),
            base.finalEpisode(),
            base.status(),
            base.positionMs(),
            base.referenceAtMs(),
            base.completed(),
            base.syncVersion(),
            base.changeVersion(),
            base.lastCause(),
            1L,
            null,
            2_000,
            3,
            false,
            NOW);

    JsonNode node = JSON.valueToTree(SyncWireState.of(afterChange, NOW, "host-changed", GRACE));

    assertThat(node.get("reportSeq").isNull()).isTrue();
    assertThat(node.get("hostReporting").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("#101 링크 없는 회차의 ott는 {NETFLIX, null, null, MISSING}")
  void missingLink() {
    assertThat(SyncWireState.of(paused(null), NOW, null, GRACE).ott())
        .isEqualTo(new OttRef("NETFLIX", null, null, "MISSING"));
  }

  @Test
  @DisplayName("스냅샷 모양은 공유 타입 여섯 칸이고 값은 이 본문의 같은 칸이다(SD-17)")
  void toSyncState() {
    SyncWireState wire = SyncWireState.of(paused("81004131"), NOW, "pause", GRACE);

    SyncState state = wire.toSyncState();

    assertThat(state)
        .isEqualTo(
            new SyncState(
                wire.episode(),
                wire.playing(),
                wire.positionMs(),
                Instant.ofEpochMilli(NOW),
                wire.syncVersion(),
                wire.ott()));
    assertThat(SyncState.class.getRecordComponents())
        .extracting(RecordComponent::getName)
        .containsExactly("episode", "playing", "positionMs", "referenceAt", "syncVersion", "ott");
  }

  static StoredSyncState withStatus(
      StoredSyncState base, String status, long positionMs, long referenceAtMs) {
    return new StoredSyncState(
        base.cowatchTitleId(),
        base.endCowatchEpisodeId(),
        base.episode(),
        base.runtimeMs(),
        base.provider(),
        base.videoId(),
        base.finalEpisode(),
        status,
        positionMs,
        referenceAtMs,
        base.completed(),
        base.syncVersion(),
        base.changeVersion(),
        base.lastCause(),
        base.reportHostVersion(),
        base.reportSeq(),
        base.reportIntervalMs(),
        base.fastReportsLeft(),
        base.hostReporting(),
        base.lastBroadcastAtMs());
  }

  @Test
  @DisplayName("FDH-376 #7 seek 보고 방송은 skip을 싣고, toResult(REST 결과)에도 같은 칸이 있다")
  void skipCarried() {
    SyncWireState wire = SyncWireState.of(paused("81004131"), NOW, "seek", "recap", GRACE);

    assertThat(JSON.valueToTree(wire).get("skip").asString()).isEqualTo("recap");
    assertThat(wire.toResult().skip()).isEqualTo("recap");
    assertThat(SyncWireState.of(paused("81004131"), NOW, "tick", GRACE).skip()).isNull();
  }
}
