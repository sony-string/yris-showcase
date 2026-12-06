package com.yris.cowatch.schedule.dto.interdomain.result;

import java.time.Instant;
import java.util.UUID;

/**
 * 편성과 방을 이은 결과 — 방 도메인이 새 방 요약과 옛 방 요약을 고치는 데 쓴다.
 *
 * @param startsAt 이은 편성의 시작 시각
 * @param previousRoomUid 이 잇기 전에 편성에 이어져 있던 방. 처음 잇는 편성이면 null
 */
public record ScheduleLinkResult(Instant startsAt, UUID previousRoomUid) {}
