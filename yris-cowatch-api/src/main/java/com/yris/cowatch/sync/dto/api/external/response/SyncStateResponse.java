package com.yris.cowatch.sync.dto.api.external.response;

import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.OttRef;

/**
 * {@code GET /v1/rooms/{roomId}/sync} 200 본문 — {@code sync.state} 방송 본문과 같은 칸 20개(SPEC §3.3, 계약 6-2
 * B 본문). 칸 순서를 바꾸지 않는다.
 *
 * @param episode 지금 회차
 * @param status 재생 상태
 * @param playing {@code status == PLAYING}
 * @param positionMs 응답 순간의 위치
 * @param referenceAt 응답 순간(ISO-8601 UTC, 밀리초 세 자리)
 * @param syncVersion 버전
 * @param changeVersion 마지막 바뀜을 받아들인 버전
 * @param reportSeq 마지막으로 받아들인 방장 순번. 첫 보고 전·교체 뒤 null
 * @param reportIntervalMs 서버가 정한 방장 보고 간격
 * @param hostReporting 방장 보고가 살아 있는지
 * @param hostGraceMs 방장 유예 길이
 * @param completed 종료 회차 완료
 * @param finalEpisode 종료 회차
 * @param ott 넷플릭스 이동 정보
 * @param cause 마지막 바뀜 원인. 초기화 뒤 바뀜이 없으면 null
 * @param skip 늘 null — 건너뛰기는 그 보고의 방송에만 싣는다(SPEC-FDH-376 §3)
 * @param autoPlayInMs 늘 null(중립값, LD-15)
 * @param autoPlayArmed 늘 false(중립값, LD-15)
 * @param runtimeMs 늘 null(중립값, LD-15)
 * @param requestId 늘 null(중립값, LD-15)
 */
public record SyncStateResponse(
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
    String requestId) {}
