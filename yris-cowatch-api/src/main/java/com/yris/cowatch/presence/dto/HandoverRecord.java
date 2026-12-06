package com.yris.cowatch.presence.dto;

import com.yris.cowatch.common.record.RoomRecord;
import java.time.Instant;
import java.util.UUID;

/**
 * 방장 위임 기록 — 유예가 끝난 방의 방장 교체 한 번. 방 기록 실행기가 비동기로 RDS에 반영한다.
 *
 * @param roomId 방
 * @param previousHostId 유예를 건 부재 방장
 * @param newHostId 교체 뒤 방장
 * @param hostVersion 교체 뒤 방장 버전 — 방마다 이 값으로 한 행
 * @param reason 교체 사유({@code GRACE_EXPIRED})
 * @param at 교체가 돌아온 시각
 */
public record HandoverRecord(
    String roomId, UUID previousHostId, UUID newHostId, long hostVersion, String reason, Instant at)
    implements RoomRecord {}
