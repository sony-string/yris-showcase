package com.yris.cowatch.common.syncstate;

import com.yris.cowatch.common.room.EpisodeRef;
import java.time.Instant;

/**
 * 방 회차가 바뀌었다 — 동기화 도메인이 서버 안에 알리는 사건. 방 도메인은 로비 요약의 현재 회차를 고친다.
 *
 * @param roomId 방
 * @param episode 바뀐 회차
 * @param syncVersion 이 변경의 동기화 버전 — 작거나 같은 버전의 사건은 받는 쪽이 버린다
 * @param at 발생 시각
 */
public record EpisodeChanged(String roomId, EpisodeRef episode, long syncVersion, Instant at) {}
