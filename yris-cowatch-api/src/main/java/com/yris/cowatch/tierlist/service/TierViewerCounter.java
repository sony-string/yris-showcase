package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.realtime.Destinations;
import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.realtime.TierSessions;
import com.yris.cowatch.tierlist.repository.TierBoardRepository;
import com.yris.cowatch.tierlist.repository.TierRedisRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.stereotype.Component;

/**
 * 보는 사람 수 — 이 서버의 티어표 구독 세션을 티어표마다 보는 사람 ZSET에 갱신하고, 센 값을 이 서버 구독자에게만 {@code viewers}로 보낸다.
 *
 * <p>원소는 {@code {서버 이름}:{세션 ID}}다(서버마다 세션 ID가 겹칠 수 있다). 지난 회차 뒤 떠난 세션은 빼고, 오래 갱신되지 않은 원소(멈춘 서버의 몫)는
 * 스크립트가 지운다. 보는 사람 키는 버려도 되는 값이라 갱신마다 수명을 다시 건다.
 *
 * <p>센 값은 추천순 정렬용 RDS 사본({@code tier_board.viewer_count})에도 쓴다(LD-15).
 */
@Slf4j
@Component
public class TierViewerCounter {

  /** 보는 사람 키 수명 — 아무 서버도 갱신하지 않으면 사라진다. */
  static final Duration VIEWERS_TTL = Duration.ofSeconds(60);

  private final TierSessions sessions;
  private final LocalSessionRegistry registry;
  private final TierRedisRepository redis;
  private final TierBoardRepository boards;
  private final SimpMessageSendingOperations messaging;
  private final Duration staleAfter;

  /** 지난 회차에 넣은 원소 — 티어표마다. 회차는 한 번에 하나만 돈다. */
  private Map<String, Set<String>> previous = new HashMap<>();

  TierViewerCounter(
      TierSessions sessions,
      LocalSessionRegistry registry,
      TierRedisRepository redis,
      TierBoardRepository boards,
      SimpMessageSendingOperations messaging,
      TierProperties properties) {
    this.sessions = sessions;
    this.registry = registry;
    this.redis = redis;
    this.boards = boards;
    this.messaging = messaging;
    this.staleAfter = properties.viewers().staleAfter();
  }

  /** 갱신 한 회차. 티어표 하나가 실패해도 나머지는 계속한다. */
  public synchronized void refreshOnce() {
    String prefix = registry.instanceId() + ":";
    Map<String, List<String>> current = sessions.boards();
    Set<String> boardIds = new LinkedHashSet<>(current.keySet());
    boardIds.addAll(previous.keySet());
    Map<String, Set<String>> next = new HashMap<>();
    for (String boardId : boardIds) {
      Set<String> members = new LinkedHashSet<>();
      current.getOrDefault(boardId, List.of()).forEach(id -> members.add(prefix + id));
      Set<String> left = new HashSet<>(previous.getOrDefault(boardId, Set.of()));
      left.removeAll(members);
      try {
        long count =
            redis.refreshViewers(
                boardId, new ArrayList<>(members), new ArrayList<>(left), staleAfter, VIEWERS_TTL);
        if (!members.isEmpty()) {
          messaging.convertAndSend(Destinations.tierTopic(boardId), TierEvents.Viewers.of(count));
        }
        // 마지막 사람이 떠나 0이 된 것도 여기서 쓴다.
        copyCount(boardId, count);
      } catch (RuntimeException e) {
        log.warn("tier viewers not refreshed boardId={} cause={}", boardId, e.toString());
        left.forEach(members::add);
      }
      if (!members.isEmpty()) {
        next.put(boardId, members);
      }
    }
    previous = next;
  }

  /** 추천순 정렬용 사본을 쓴다 — 실패하면 다음 회차·정리 회차가 다시 맞춘다. */
  private void copyCount(String boardId, long count) {
    try {
      boards.updateViewerCount(boardId, count);
    } catch (RuntimeException e) {
      log.warn("tier viewer count not copied boardId={} cause={}", boardId, e.toString());
    }
  }
}
