package com.yris.cowatch.room.service;

import com.yris.cowatch.common.room.RoomBrief;
import com.yris.cowatch.common.room.RoomBriefs;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** 방의 짧은 정보 — 로비 요약에서 방제·작품명·지금 회차·방 종류만 옮긴다. */
@Service
public class RoomBriefsImpl implements RoomBriefs {

  private final RoomRedisRepository redis;

  public RoomBriefsImpl(RoomRedisRepository redis) {
    this.redis = redis;
  }

  @Override
  public Optional<RoomBrief> find(String roomId) {
    return redis
        .findSummary(roomId)
        .map(
            summary ->
                new RoomBrief(
                    summary.title(),
                    summary.anime() == null ? null : summary.anime().title(),
                    summary.nowEpisode(),
                    summary.visibility()));
  }
}
