package com.yris.cowatch.room.service;

import com.yris.cowatch.room.repository.RoomRedisRepository;
import org.springframework.stereotype.Service;

/**
 * 시청자 수 포트 — 실시간 접속 기능이 시청자 수가 바뀔 때 부른다. 방의 네 시청자 점수 집합을 스크립트 한 번으로 고친다.
 *
 * <p>방 상태가 없으면(끝났거나 되살아나기 전) 아무것도 쓰지 않고 성공으로 끝낸다 — 끝난 방을 집합에 되살리지 않는다. 되살아난 방은 시청자 0에서 다시 시작하므로 부르는
 * 쪽이 다시 맞춘다.
 */
@Service
public class LobbyViewerCount {

  private final RoomRedisRepository redis;

  public LobbyViewerCount(RoomRedisRepository redis) {
    this.redis = redis;
  }

  /**
   * @param roomId 방
   * @param viewerCount 지금 접속자 수(사용자 기준)
   */
  public void update(String roomId, long viewerCount) {
    redis
        .findState(roomId)
        .ifPresent(
            state ->
                redis.updateViewers(
                    roomId, state.cowatchTitleId(), state.visibility(), viewerCount));
  }
}
