package com.yris.cowatch.room.dto.interdomain.query;

import com.yris.cowatch.common.room.RoomVisibility;

/**
 * 로비 목록 한 페이지 조건 — 형식 검증을 지난 요청 값. 빈 문자열은 아직 걷지 않았다(서비스가 없는 값으로 본다).
 *
 * @param sort 정렬 API 값. 없으면 null
 * @param visibility 방 종류. 없으면 null
 * @param cowatchTitleId 같이보기 작품. 없으면 null
 * @param title 검색어 원문. 없으면 null
 * @param cursor 다음 커서. 없으면 null
 */
public record LobbyPageQuery(
    String sort, RoomVisibility visibility, Long cowatchTitleId, String title, String cursor) {}
