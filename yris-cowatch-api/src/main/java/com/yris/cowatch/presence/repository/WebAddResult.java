package com.yris.cowatch.presence.repository;

/**
 * 채팅 전용 연결 추가 결과 — 유예·빈 방 원소를 건드리지 않으므로 결과값과 첫 연결 여부뿐이다.
 *
 * @param outcome 결과
 * @param firstConnection 그 사용자의 그 방 첫 채팅 전용 연결인지 — 발행 요청 계기
 */
public record WebAddResult(AddResult.Outcome outcome, boolean firstConnection) {}
