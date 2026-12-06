package com.yris.cowatch.room.repository;

import java.util.List;

/**
 * 로비 한 페이지를 읽은 결과 — 한 시점의 값이다.
 *
 * @param entries 커서 다음 멤버(고아 포함), 정렬 방향대로
 * @param total 고른 집합의 크기(고아 포함)
 */
public record LobbyPageRead(List<LobbyEntry> entries, long total) {}
