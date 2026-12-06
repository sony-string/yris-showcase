package com.yris.cowatch.presence.repository;

/**
 * 타이머 확인 결과.
 *
 * @param roomAbsent 방 상태가 없어 아무것도 쓰지 않았는지
 * @param emptyStarted 빈 방 원소를 새로 걸었는지
 * @param graceStarted 방장 유예를 새로 걸었는지
 */
public record EnsureResult(boolean roomAbsent, boolean emptyStarted, boolean graceStarted) {}
