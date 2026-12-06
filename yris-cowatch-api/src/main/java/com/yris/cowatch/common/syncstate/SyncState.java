package com.yris.cowatch.common.syncstate;

import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.OttRef;
import java.time.Instant;

/**
 * 방의 기준 동기화 상태 — 동기화 도메인이 준다. 방 스냅샷의 {@code sync}가 이 모양이다.
 *
 * @param episode 지금 회차
 * @param playing 재생 중인지
 * @param positionMs 기준 시점의 재생 위치
 * @param referenceAt 기준 시점(서버 시각)
 * @param syncVersion 기준 상태가 바뀔 때마다 1씩 오른다
 * @param ott 지금 회차의 OTT 이동 정보
 */
public record SyncState(
    EpisodeRef episode,
    boolean playing,
    long positionMs,
    Instant referenceAt,
    long syncVersion,
    OttRef ott) {}
