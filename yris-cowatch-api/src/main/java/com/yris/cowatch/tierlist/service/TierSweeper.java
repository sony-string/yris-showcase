package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.tierlist.repository.TierBoardRepository;
import com.yris.cowatch.tierlist.repository.TierRedisRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 유휴 티어표 정리 — 정리 잠금을 잡은 서버 하나가 오래 이동이 없는 티어표를 Redis에서 내린다. RDS에 다 반영된 것만 내린다.
 *
 * <p>성공한 회차는 잠금을 풀지 않는다 — 잠금 수명이 주기와 같아 클러스터 전체에서 주기마다 한 번이 된다. 실패한 회차만 풀어 다음 서버가 곧바로 이어받게 한다.
 *
 * <p>같은 회차가 보는 사람 수 RDS 사본도 Redis 수와 맞춘다 — 구독자를 가진 서버가 죽어 0을 쓰지 못한 티어표를 바로잡는다(LD-15).
 */
@Slf4j
@Component
public class TierSweeper {

  private final TierRedisRepository redis;
  private final TierBoardRepository boards;
  private final Clock clock;
  private final Duration lockTtl;
  private final Duration idleAfter;
  private final int batch;
  private final Duration viewersStaleAfter;

  TierSweeper(
      TierRedisRepository redis,
      TierBoardRepository boards,
      Clock clock,
      TierProperties properties) {
    this.redis = redis;
    this.boards = boards;
    this.clock = clock;
    this.lockTtl = properties.sweep().interval();
    this.idleAfter = properties.sweep().idleAfter();
    this.batch = properties.sweep().batch();
    this.viewersStaleAfter = properties.viewers().staleAfter();
  }

  /**
   * 정리 한 회차.
   *
   * @return 내린 티어표 수 — 잠금을 잡지 못했으면 0
   */
  public int sweepOnce() {
    String token = UUID.randomUUID().toString();
    if (!redis.tryLock(token, lockTtl)) {
      return 0;
    }
    long cutoff = clock.millis() - idleAfter.toMillis();
    int unloaded = 0;
    boolean failed = false;
    try {
      for (String boardId : redis.idleBoards(cutoff, batch)) {
        try {
          Long rdsSeq = boards.seqOf(boardId).orElse(null);
          if ("unloaded".equals(redis.sweep(boardId, rdsSeq, cutoff))) {
            unloaded++;
          }
        } catch (RuntimeException e) {
          failed = true;
          log.warn("tier sweep skipped board boardId={} cause={}", boardId, e.toString());
        }
      }
      List<String> viewed = boards.uidsWithViewers();
      List<Long> counts = redis.viewerCounts(viewed, viewersStaleAfter);
      for (int i = 0; i < viewed.size(); i++) {
        boards.updateViewerCount(viewed.get(i), counts.get(i));
      }
    } catch (RuntimeException e) {
      failed = true;
      log.warn("tier sweep failed — retrying next round cause={}", e.toString());
    }
    if (failed) {
      release(token);
    }
    return unloaded;
  }

  private void release(String token) {
    try {
      redis.releaseLock(token);
    } catch (RuntimeException e) {
      log.warn("tier sweep lock not released — expires by itself cause={}", e.toString());
    }
  }
}
