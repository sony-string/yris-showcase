package com.yris.cowatch.room.repository;

/**
 * 로비 집합에서 꺼낸 멤버 하나.
 *
 * @param roomId 방
 * @param score 그 집합의 점수 — 다음 커서가 이 값이다
 * @param summary 로비 요약. 요약이 빠진 고아 멤버면 null
 * @param viewerCount 전체 시청자 점수에서 꺼낸 시청자 수. 점수가 없으면 0
 */
public record LobbyEntry(String roomId, long score, RoomSummary summary, long viewerCount) {}
