package com.yris.cowatch.common.event;

import com.yris.cowatch.common.room.RoomSnapshot;
import java.time.Instant;

/**
 * 방이 만들어졌다 — 방 행 커밋과 Redis 생성 뒤에 한 번 낸다. 동기화 도메인이 초기 동기화 상태를 세운다.
 *
 * <p>Redis에서 빠진 방을 되살려도 다시 내지 않는다 — 복구된 방의 동기화 상태는 동기화 도메인이 스스로 다시 세운다.
 *
 * @param room 방장이 받는 모양의 스냅샷
 * @param at 발생 시각
 * @param createdBySystem 봇이 연 방 — 만든 계정이 시스템 계정이면 참(방 행과 같은 값)
 */
public record RoomCreated(RoomSnapshot room, Instant at, boolean createdBySystem) {}
