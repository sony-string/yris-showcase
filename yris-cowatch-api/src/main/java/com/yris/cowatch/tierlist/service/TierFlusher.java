package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.tierlist.repository.TierBoardRepository;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.PlacementRow;
import com.yris.cowatch.tierlist.repository.TierRedisRepository;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.TierState;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Redis → RDS 반영 — {@code dirty}에서 티어표를 꺼내 티어표마다 트랜잭션 하나로 seq·마지막 이동 시각·배치를 고친다.
 *
 * <p>RDS seq가 새 seq보다 작을 때만 쓴다. 같은 반영이 두 번 돌거나 두 서버가 같은 티어표를 반영해도 낮은 seq 쓰기는 0행이 된다. 배치는 S~D 중 작품
 * 풀(ACTIVE·ARCHIVED)에 있는 작품만 넣는다. 반영 중 오류가 나면 그 회차를 멈추고 아직 반영하지 못한 티어표를 {@code dirty}에 되돌린다.
 */
@Slf4j
@Component
public class TierFlusher {

  private final TierRedisRepository redis;
  private final TierBoardRepository boards;
  private final TierPoolCache poolCache;
  private final TransactionTemplate transaction;
  private final int batch;

  TierFlusher(
      TierRedisRepository redis,
      TierBoardRepository boards,
      TierPoolCache poolCache,
      TransactionTemplate transaction,
      TierProperties properties) {
    this.redis = redis;
    this.boards = boards;
    this.poolCache = poolCache;
    this.transaction = transaction;
    this.batch = properties.flush().batch();
  }

  /**
   * 반영 한 회차.
   *
   * @return RDS를 고친 티어표 수
   */
  public int flushOnce() {
    List<String> boardIds = redis.popDirty(batch);
    int written = 0;
    for (int i = 0; i < boardIds.size(); i++) {
      try {
        if (flush(boardIds.get(i))) {
          written++;
        }
      } catch (RuntimeException e) {
        List<String> rest = boardIds.subList(i, boardIds.size());
        log.warn(
            "tier flush stopped — returning boards to dirty count={} cause={}",
            rest.size(),
            e.toString());
        restore(rest);
        break;
      }
    }
    return written;
  }

  private boolean flush(String boardId) {
    TierState state = redis.state(boardId);
    if (state == null) {
      return false;
    }
    TierPoolCache.Pool pool = poolCache.pool();
    List<PlacementRow> placements = new ArrayList<>();
    state
        .items()
        .forEach(
            (itemId, placement) -> {
              if (!"U".equals(placement.tier()) && pool.find(itemId) != null) {
                placements.add(
                    new PlacementRow(itemId, placement.tier(), placement.key(), placement.seq()));
              }
            });
    Boolean written =
        transaction.execute(
            status -> {
              Optional<Long> id =
                  boards.advance(boardId, state.seq(), Instant.ofEpochMilli(state.at()));
              id.ifPresent(boardRowId -> boards.replacePlacements(boardRowId, placements));
              return id.isPresent();
            });
    return Boolean.TRUE.equals(written);
  }

  private void restore(List<String> boardIds) {
    try {
      redis.markDirty(boardIds);
    } catch (RuntimeException e) {
      log.error(
          "tier flush lost dirty marks — boards resync on next move or open count={} cause={}",
          boardIds.size(),
          e.toString());
    }
  }
}
