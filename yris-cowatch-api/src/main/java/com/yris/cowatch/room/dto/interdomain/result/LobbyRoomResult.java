package com.yris.cowatch.room.dto.interdomain.result;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomHost;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import java.time.Instant;

/**
 * 로비 목록의 방 한 줄 — 로비 요약에 포스터 주소·방장 닉네임·시청자 수를 붙인 값. 동기화 위치·영상 주소 같은 그 밖의 회차 정보는 싣지 않는다(방 OTT만 싣는다).
 *
 * @param roomId 방
 * @param title 방제
 * @param status 늘 {@code LIVE}
 * @param visibility 방 종류
 * @param anime 작품 — 요약에 저장한 값(포스터는 절대 주소, 배너가 없으면 배너 자리에 목록용 주소)
 * @param episodeRange 회차 범위
 * @param nowEpisode 지금 회차
 * @param host 방장 — 닉네임을 풀지 못하면 닉네임·코드가 null
 * @param viewerCount 시청자 수
 * @param createdAt 생성 시각
 * @param endedAt 늘 null
 * @param scheduledStartsAt 편성 방이면 그 편성의 시작 시각, 아니면 null
 * @param provider 방 OTT — 로비 요약 값
 */
public record LobbyRoomResult(
    String roomId,
    String title,
    RoomStatus status,
    RoomVisibility visibility,
    RoomAnime anime,
    EpisodeRange episodeRange,
    EpisodeRef nowEpisode,
    RoomHost host,
    long viewerCount,
    Instant createdAt,
    Instant endedAt,
    Instant scheduledStartsAt,
    OttProvider provider) {}
