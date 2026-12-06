package com.yris.cowatch.presence.repository;

/**
 * 위임 완료 결과.
 *
 * @param absentHostConnections 부재 방장의 연결 수
 * @param graceStarted 새 방장의 연결이 없어 새 유예를 걸었는지
 */
public record HandoverResult(long absentHostConnections, boolean graceStarted) {}
