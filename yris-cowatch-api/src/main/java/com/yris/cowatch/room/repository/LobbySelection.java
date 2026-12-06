package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.room.RoomVisibility;

/**
 * 로비 목록이 읽을 집합과 방향.
 *
 * @param cowatchTitleId 같이보기 작품. 없으면 전체
 * @param visibility 방 종류. 없으면 전체
 * @param byViewers 시청자 점수 집합이면 true, 생성 점수 집합이면 false
 * @param descending 점수 큰 것부터면 true
 */
public record LobbySelection(
    Long cowatchTitleId, RoomVisibility visibility, boolean byViewers, boolean descending) {

  String key() {
    String scope = RoomRedisKeys.scope(cowatchTitleId, visibility);
    return byViewers ? RoomRedisKeys.viewers(scope) : RoomRedisKeys.created(scope);
  }
}
