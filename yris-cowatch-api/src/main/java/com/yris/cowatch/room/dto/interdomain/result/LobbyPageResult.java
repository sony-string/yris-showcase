package com.yris.cowatch.room.dto.interdomain.result;

import java.util.List;

/**
 * 로비 목록 한 페이지.
 *
 * @param items 방
 * @param animes 작품 후보 — 방 종류·작품·검색어·페이지와 무관하다
 * @param nextCursor 다음 페이지 커서. 끝이면 null
 * @param total 필터·검색을 모두 적용한 방 수
 */
public record LobbyPageResult(
    List<LobbyRoomResult> items, List<LobbyAnimeResult> animes, String nextCursor, long total) {}
