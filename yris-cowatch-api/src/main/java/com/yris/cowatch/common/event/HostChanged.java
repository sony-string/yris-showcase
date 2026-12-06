package com.yris.cowatch.common.event;

import java.time.Instant;
import java.util.UUID;

/**
 * 방장이 바뀌었다(또는 같은 값으로 다시 맞췄다) — 쓰기 포트가 RDS와 Redis를 맞춘 뒤 Redis의 현재 값으로 낸다. 받는 쪽은 버전으로 멱등하게 처리한다.
 *
 * @param roomId 방
 * @param newHostId 지금 방장
 * @param hostVersion 지금 방장 버전
 * @param reason {@code GRACE_EXPIRED}(유예 만료 위임 — 사유는 이것 하나다)
 * @param at 발생 시각
 */
public record HostChanged(
    String roomId, UUID newHostId, long hostVersion, String reason, Instant at) {}
