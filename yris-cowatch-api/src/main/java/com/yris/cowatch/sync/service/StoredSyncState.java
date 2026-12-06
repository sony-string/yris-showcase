package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRef;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Redis 동기화 상태 hash 한 벌을 읽은 값(SPEC §5.1). 쓰기는 스크립트만 한다.
 *
 * <p>새 칸이 없는 옛 hash(배포 전 모양)는 기본값으로 읽는다 — 바뀜 버전은 버전, 보고 간격은 재생 상태의 기본값, 방장 보고는 끊김. 옛 칸 다섯은 읽지 않는다.
 * 마지막 바뀜 원인이 바뀜 보고 원인이 아니면(배포 전 조작·타이머 이름 {@code advance}·{@code host-changed} 등) 바뀜이 없는 것으로
 * 읽는다(SPEC §5.1).
 *
 * @param cowatchTitleId 방 작품
 * @param endCowatchEpisodeId 방 범위 끝 회차
 * @param episode 지금 회차
 * @param runtimeMs 저장 러닝타임(종료 회차 완료에만 쓴다). 없으면 null
 * @param provider 방 OTT — 칸이 없는 옛 hash(롤링 중 옛 태스크가 만든 상태)는 {@code NETFLIX}
 * @param videoId 지금 회차 방 OTT 영상 코드 — 새 칸 {@code videoId}를 먼저, 없으면 옛 칸 {@code netflixVideoId}를 읽는다
 *     (SPEC-FDH-409-cowatch-api §3.7). 링크가 없으면 null
 * @param finalEpisode 종료 회차인지
 * @param status {@code PREPARING}·{@code PLAYING}·{@code PAUSED}·{@code BUFFERING}·{@code AD}
 * @param positionMs 마지막으로 받아들인 방장 보고 위치
 * @param referenceAtMs 그 위치를 받아들인 시각(Redis epoch ms)
 * @param completed 종료 회차 완료
 * @param syncVersion 버전
 * @param changeVersion 마지막 바뀜을 받아들인 버전
 * @param lastCause 마지막 바뀜 원인. 초기화 뒤 바뀜이 없으면 null
 * @param reportHostVersion 마지막으로 받아들인 보고(또는 교체)의 방장 버전. 없으면 null
 * @param reportSeq 마지막으로 받아들인 보고 순번. 첫 보고 전·교체 뒤 null
 * @param reportIntervalMs 서버가 정한 보고 간격 n
 * @param fastReportsLeft 교체 직후 간격으로 남은 보고 수
 * @param hostReporting 방장 보고가 살아 있는지
 * @param lastBroadcastAtMs 마지막 방송 시각. 방송이 없었으면 null
 */
record StoredSyncState(
    long cowatchTitleId,
    long endCowatchEpisodeId,
    EpisodeRef episode,
    Long runtimeMs,
    OttProvider provider,
    String videoId,
    boolean finalEpisode,
    String status,
    long positionMs,
    long referenceAtMs,
    boolean completed,
    long syncVersion,
    long changeVersion,
    String lastCause,
    Long reportHostVersion,
    Long reportSeq,
    long reportIntervalMs,
    int fastReportsLeft,
    boolean hostReporting,
    Long lastBroadcastAtMs) {

  static final String PLAYING = "PLAYING";

  /** 마지막 바뀜 원인이 될 수 있는 값 — {@code tick}이 아닌 보고 원인(SPEC §5.1). */
  static final Set<String> CHANGE_CAUSES =
      Set.of("play", "pause", "seek", "buffer", "ad", "episode", "newhost");

  static StoredSyncState parse(
      Map<String, String> hash, JsonMapper json, SyncProperties.Interval intervals) {
    String status = hash.get("status");
    long syncVersion = Long.parseLong(hash.get("syncVersion"));
    Long changeVersion = optionalLong(hash.get("changeVersion"));
    Long reportIntervalMs = optionalLong(hash.get("reportIntervalMs"));
    Long fastReportsLeft = optionalLong(hash.get("fastReportsLeft"));
    return new StoredSyncState(
        Long.parseLong(hash.get("cowatchTitleId")),
        Long.parseLong(hash.get("endCowatchEpisodeId")),
        episode(json.readTree(hash.get("episode"))),
        optionalLong(hash.get("runtimeMs")),
        OttProvider.orNetflix(hash.get("provider")),
        hash.get("videoId") != null ? hash.get("videoId") : hash.get("netflixVideoId"),
        "1".equals(hash.get("final")),
        status,
        Long.parseLong(hash.get("positionMs")),
        Long.parseLong(hash.get("referenceAt")),
        "1".equals(hash.get("completed")),
        syncVersion,
        changeVersion == null ? syncVersion : changeVersion,
        changeCause(hash.get("lastCause")),
        optionalLong(hash.get("reportHostVersion")),
        optionalLong(hash.get("reportSeq")),
        reportIntervalMs == null ? intervals.defaultFor(status) : reportIntervalMs,
        fastReportsLeft == null ? 0 : fastReportsLeft.intValue(),
        "1".equals(hash.get("hostReporting")),
        optionalLong(hash.get("lastBroadcastAt")));
  }

  /**
   * 지금 위치 — 재생 중이면 경과를 더한다. 버퍼링·광고는 흐르지 않는다. 러닝타임으로 자르지 않는다. Redis 시각이 뒤로 가 경과가 음수여도 0 아래로 내리지
   * 않는다(받는 쪽은 음수 위치의 메시지를 통째로 버린다).
   */
  long positionAt(long nowMs) {
    return PLAYING.equals(status) ? Math.max(0, positionMs + (nowMs - referenceAtMs)) : positionMs;
  }

  private static String changeCause(String value) {
    return value != null && CHANGE_CAUSES.contains(value) ? value : null;
  }

  private static EpisodeRef episode(JsonNode node) {
    return new EpisodeRef(
        node.get("cowatchEpisodeId").asLong(),
        optionalInt(node, "season"),
        optionalInt(node, "episode"));
  }

  private static Integer optionalInt(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asInt();
  }

  private static Long optionalLong(String value) {
    return value == null ? null : Long.valueOf(value);
  }
}
