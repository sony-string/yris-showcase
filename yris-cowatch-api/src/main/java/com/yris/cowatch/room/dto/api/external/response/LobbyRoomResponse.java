package com.yris.cowatch.room.dto.api.external.response;

import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomHost;
import java.time.Instant;

/**
 * 로비 목록의 방 요약 — 없는 값은 생략하지 않고 null로 싣는다. 상태·종류는 문자열이다.
 *
 * @param roomId {@code r_} + 32자
 * @param title 방제
 * @param status {@code LIVE}
 * @param visibility {@code PUBLIC}·{@code PRIVATE}
 * @param anime 작품
 * @param episodeRange 회차 범위
 * @param nowEpisode 지금 회차
 * @param host 방장
 * @param viewerCount 시청자 수
 * @param createdAt 생성 시각
 * @param endedAt null
 * @param scheduledStartsAt 편성 방이면 그 편성의 시작 시각, 아니면 null
 * @param provider 방 OTT({@code NETFLIX}·{@code TVING}·{@code COUPANG_PLAY}) — 늘 값
 */
public record LobbyRoomResponse(
    String roomId,
    String title,
    String status,
    String visibility,
    RoomAnime anime,
    EpisodeRange episodeRange,
    EpisodeRef nowEpisode,
    RoomHost host,
    long viewerCount,
    Instant createdAt,
    Instant endedAt,
    Instant scheduledStartsAt,
    String provider) {}
