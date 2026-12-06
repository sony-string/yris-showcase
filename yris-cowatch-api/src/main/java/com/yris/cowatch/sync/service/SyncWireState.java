package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.OttRef;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.sync.dto.interdomain.result.SyncStateResult;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * {@code sync.state} 방송 본문 — 칸 20개(SPEC §3.2, 계약 6-2 B 본문). 칸 순서를 바꾸지 않는다.
 *
 * <p>위치는 {@code nowMs}(Redis 시각) 기준으로 계산해 싣는다. {@code referenceAt}은 그 지금이고 밀리초 세 자리를 늘 싣는다. 끝의
 * 넷({@code autoPlayInMs}·{@code autoPlayArmed}·{@code runtimeMs}·{@code requestId})은 한 릴리스 동안만 싣는
 * 중립값이다(LD-15).
 *
 * @param episode 지금 회차
 * @param status 재생 상태
 * @param playing {@code status == PLAYING}
 * @param positionMs 지금 위치
 * @param referenceAt 위치를 계산한 지금(ISO-8601 UTC, 밀리초 세 자리)
 * @param syncVersion 버전
 * @param changeVersion 마지막 바뀜을 받아들인 버전
 * @param reportSeq 마지막으로 받아들인 방장 순번. 첫 보고 전·교체 뒤 null
 * @param reportIntervalMs 서버가 정한 방장 보고 간격
 * @param hostReporting 방장 보고가 살아 있는지
 * @param hostGraceMs 방장 유예 길이
 * @param completed 종료 회차 완료
 * @param finalEpisode 종료 회차
 * @param ott 방 OTT 이동 정보 — {@code provider}는 방 OTT, {@code url}은 그 OTT 시청 주소
 * @param cause 방송은 이번 방송 원인, REST는 마지막 바뀜 원인(초기화 뒤 바뀜이 없으면 null)
 * @param skip 이 방송을 낳은 {@code seek} 보고의 건너뛰기({@code intro}·{@code recap}). 그 밖의 방송과 REST는 null
 *     (SPEC-FDH-376 §3)
 * @param autoPlayInMs 늘 null(중립값)
 * @param autoPlayArmed 늘 false(중립값)
 * @param runtimeMs 늘 null(중립값)
 * @param requestId 늘 null(중립값)
 */
public record SyncWireState(
    EpisodeRef episode,
    String status,
    boolean playing,
    long positionMs,
    String referenceAt,
    long syncVersion,
    long changeVersion,
    Long reportSeq,
    long reportIntervalMs,
    boolean hostReporting,
    long hostGraceMs,
    boolean completed,
    boolean finalEpisode,
    OttRef ott,
    String cause,
    String skip,
    Long autoPlayInMs,
    boolean autoPlayArmed,
    Long runtimeMs,
    String requestId) {

  private static final DateTimeFormatter REFERENCE_AT =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

  static SyncWireState of(StoredSyncState state, long nowMs, String cause, long hostGraceMs) {
    return of(state, nowMs, cause, null, hostGraceMs);
  }

  static SyncWireState of(
      StoredSyncState state, long nowMs, String cause, String skip, long hostGraceMs) {
    return new SyncWireState(
        state.episode(),
        state.status(),
        StoredSyncState.PLAYING.equals(state.status()),
        state.positionAt(nowMs),
        referenceAt(nowMs),
        state.syncVersion(),
        state.changeVersion(),
        state.reportSeq(),
        state.reportIntervalMs(),
        state.hostReporting(),
        hostGraceMs,
        state.completed(),
        state.finalEpisode(),
        ott(state.provider(), state.videoId()),
        cause,
        skip,
        null,
        false,
        null,
        null);
  }

  /** 방 스냅샷이 싣는 모양 — 공유 타입의 여섯 칸(계약 6-2, SD-17)이고 값은 이 본문의 같은 칸이다. 그 밖 칸은 이 본문에만 있다. */
  SyncState toSyncState() {
    return new SyncState(
        episode, playing, positionMs, Instant.parse(referenceAt), syncVersion, ott);
  }

  SyncStateResult toResult() {
    return new SyncStateResult(
        episode,
        status,
        playing,
        positionMs,
        referenceAt,
        syncVersion,
        changeVersion,
        reportSeq,
        reportIntervalMs,
        hostReporting,
        hostGraceMs,
        completed,
        finalEpisode,
        ott,
        cause,
        skip,
        autoPlayInMs,
        autoPlayArmed,
        runtimeMs,
        requestId);
  }

  /** 밀리초 세 자리를 늘 싣는 ISO-8601 UTC — 0이면 {@code .000Z}. */
  static String referenceAt(long epochMs) {
    return REFERENCE_AT.format(Instant.ofEpochMilli(epochMs));
  }

  /** 링크가 있으면 그 OTT 시청 주소와 {@code OK}, 없으면 영상 코드·주소 null과 {@code MISSING}. */
  static OttRef ott(OttProvider provider, String videoId) {
    return videoId == null
        ? new OttRef(provider.name(), null, null, "MISSING")
        : new OttRef(provider.name(), videoId, provider.watchUrl(videoId), "OK");
  }
}
