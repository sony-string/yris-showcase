package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;

/**
 * 동기화 초기화에 드는 방 범위 — 방 스냅샷에서 읽는 유일한 자리다.
 *
 * @param roomId 방
 * @param live 열린 방인지 — 초기화는 열린 방에만 한다(SD-20)
 * @param cowatchTitleId 작품
 * @param startCowatchEpisodeId 범위 시작 회차
 * @param endCowatchEpisodeId 범위 끝 회차
 * @param provider 방 OTT — 싱크 상태 {@code provider}로 한 번 쓴다
 */
record SyncRoomScope(
    String roomId,
    boolean live,
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    OttProvider provider) {

  static SyncRoomScope from(RoomSnapshot room) {
    return new SyncRoomScope(
        room.roomId(),
        room.status() == RoomStatus.LIVE,
        room.anime().cowatchTitleId(),
        room.episodeRange().start().cowatchEpisodeId(),
        room.episodeRange().end().cowatchEpisodeId(),
        room.provider());
  }
}
