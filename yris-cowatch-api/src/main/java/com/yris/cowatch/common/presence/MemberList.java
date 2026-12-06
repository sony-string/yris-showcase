package com.yris.cowatch.common.presence;

import java.util.Set;
import java.util.UUID;

/**
 * 스냅샷용 참여자 목록.
 *
 * @param memberVersion 목록 버전 — 이후 변화분 이벤트는 이 값 + 1부터 이어진다
 * @param userIds 마지막으로 발행한 참여자
 */
public record MemberList(long memberVersion, Set<UUID> userIds) {}
