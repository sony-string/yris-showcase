package com.yris.cowatch.common.event;

import java.time.Instant;
import java.util.UUID;

/**
 * 참여자가 강퇴됐다 — 처음 강퇴될 때 한 번 낸다. 강퇴 기록과 방 방송이 이 사건을 받는다.
 *
 * @param roomId 방
 * @param userId 강퇴된 사용자
 * @param kickedBy 강퇴를 실행한 방장
 * @param at 발생 시각
 */
public record MemberKicked(String roomId, UUID userId, UUID kickedBy, Instant at) {}
