package com.yris.cowatch.sync.repository;

import com.yris.cowatch.common.catalog.OttProvider;

/**
 * 초기화 스크립트 인자.
 *
 * @param roomId 방
 * @param cowatchTitleId 방 작품
 * @param endCowatchEpisodeId 방 범위 끝 회차
 * @param episodeJson 시작 회차 JSON {@code {"cowatchEpisodeId":…,"season":…,"episode":…}}
 * @param videoId 시작 회차 방 OTT 영상 코드. 링크가 없으면 null
 * @param runtimeMs 시작 회차 러닝타임. 없으면 null
 * @param finalEpisode 시작 회차가 종료 회차인지
 * @param preparingIntervalMs 준비중 보고 간격
 * @param recheckMs 침묵 예약까지 — 다시 잡는 간격
 * @param provider 방 OTT — 싱크 상태 {@code provider}. 넷플릭스 방은 옛 {@code netflixVideoId}도 같은 값으로 쓴다
 */
public record SyncInitArgs(
    String roomId,
    long cowatchTitleId,
    long endCowatchEpisodeId,
    String episodeJson,
    String videoId,
    Long runtimeMs,
    boolean finalEpisode,
    long preparingIntervalMs,
    long recheckMs,
    OttProvider provider) {}
