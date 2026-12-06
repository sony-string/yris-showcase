package com.yris.cowatch.common.syncstate;

import com.yris.cowatch.common.room.EpisodeRef;
import java.time.Instant;

/**
 * 회차 재생이 끝났다 — 동기화 도메인이 매 회차 완료마다 알린다. 방을 끝낼지는 방 도메인이 범위 끝 회차와 비교해 정한다.
 *
 * @param roomId 방
 * @param episode 끝난 회차
 * @param syncVersion 이 완료의 동기화 버전
 * @param at 발생 시각
 */
public record EpisodeCompleted(String roomId, EpisodeRef episode, long syncVersion, Instant at) {}
