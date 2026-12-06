package com.yris.cowatch.common.realtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * 티어표 세션 표 — {@code /v1/tier-ws}로 들어온 토큰 없는 세션의 방문자 번호·표시 이름·IP·구독을 들고, IP당 세션 수·세션당 구독 수·세션당 드래그
 * 표시 빈도를 묶는다.
 *
 * <p>방 세션 표({@link LocalSessionRegistry})와 따로 둔다. 티어표 세션은 회원이 아니어서 방 판정·접속 상태·감사·제어 명령의 대상이 아니다.
 * 들어온 엔드포인트가 세션 종류를 정하고({@link #MARKER}가 핸드셰이크에서 표시한다), 인터셉터는 세션 속성 {@link #TIER_SESSION}으로 가른다.
 * 표시가 없는 세션은 방 세션이다 — 표시를 잃어도 토큰 검사 쪽으로 떨어진다.
 *
 * <p>티어표 토픽 구독이 생길 때 그 티어표의 브리지 바인딩 참조를 하나 잡고, 구독 해제·끊김 때 푼다. 한 세션의 구독 변경은 그 세션 원소의 잠금 안에서 한다.
 */
@Component
public class TierSessions {

  /** 세션 속성 이름 — 티어표 엔드포인트로 들어온 세션이면 {@link Boolean#TRUE}. */
  public static final String TIER_SESSION = "tierSession";

  /** 세션당 구독 상한 — 오류 큐와 티어표 하나, 또는 티어표 둘. */
  static final int MAX_SUBSCRIPTIONS = 2;

  /** 티어표 엔드포인트의 핸드셰이크 표시. */
  static final HandshakeInterceptor MARKER =
      new HandshakeInterceptor() {
        @Override
        public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes) {
          attributes.put(TIER_SESSION, Boolean.TRUE);
          return true;
        }

        @Override
        public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception) {
          // 넣을 것은 핸드셰이크 전에 다 넣었다.
        }
      };

  /**
   * 티어표 세션 하나.
   *
   * @param sessionId STOMP 세션 id
   * @param visitorId CONNECT의 방문자 번호 — 레이트리밋에 쓴다
   * @param displayName 이벤트 {@code by}에 싣는 표시 이름, 없으면 null
   * @param clientIp 핸드셰이크의 클라이언트 IP, 모르면 null
   * @param sid 드래그 표시를 가르는 8자리 16진수 — 연결마다 새로 정한다
   */
  public record TierSession(
      String sessionId, UUID visitorId, String displayName, String clientIp, String sid) {}

  /** 구독 판정. */
  enum Subscribed {
    /** 받아들였다(같은 id·같은 목적지의 다시 구독 포함). */
    OK,
    /** 같은 목적지를 다른 id로, 또는 쓰고 있는 id로 다른 목적지를 구독했다. */
    DUPLICATE,
    /** 구독 상한이 찼다. */
    LIMIT,
    /** 표에 없는 세션이다. */
    UNKNOWN
  }

  private static final class Entry {

    final TierSession session;

    /** 구독 id → 목적지. */
    final Map<String, String> destinations = new HashMap<>();

    /** 티어표 토픽 구독 id → 티어표 ID — 바인딩 참조를 잡은 구독만. */
    final Map<String, String> boards = new HashMap<>();

    final DragBudget drag;

    boolean removed;

    Entry(TierSession session, DragBudget drag) {
      this.session = session;
      this.drag = drag;
    }
  }

  /**
   * 드래그 표시 프레임 버킷 — 연결 하나에 하나, 메모리에 둔다. 초당 {@code perSecond}개가 다시 차고 최대 {@code burst}개다. 잠금은 부르는
   * 쪽(세션 원소)이 잡는다.
   *
   * <p>다른 쓰기처럼 Redis 버킷을 쓰지 않는다: 드래그는 프레임마다 오고 연결에 묶인 값이라, 프레임마다 Redis를 부르면 줄이려던 부하를 Redis로 옮길 뿐이다.
   */
  static final class DragBudget {

    private static final double NANOS_PER_SECOND = 1_000_000_000d;

    private final int burst;
    private final double perNano;
    private double tokens;
    private long last;

    DragBudget(int burst, int perSecond, long now) {
      this.burst = burst;
      this.perNano = perSecond / NANOS_PER_SECOND;
      this.tokens = burst;
      this.last = now;
    }

    /**
     * @param now {@link System#nanoTime()} 값
     * @return 토큰 하나를 썼으면 true — 비었으면 false
     */
    boolean take(long now) {
      tokens = Math.min(burst, tokens + (now - last) * perNano);
      last = now;
      if (tokens < 1) {
        return false;
      }
      tokens -= 1;
      return true;
    }
  }

  private final Map<String, Entry> sessions = new ConcurrentHashMap<>();
  private final Map<String, Integer> perIp = new ConcurrentHashMap<>();
  private final RoomBinding binding;
  private final int maxSessionsPerIp;
  private final int dragBurst;
  private final int dragPerSecond;

  /**
   * @param maxSessionsPerIp 같은 IP의 세션 상한
   * @param dragBurst 연결마다 드래그 표시 프레임을 한 번에 몇 개까지 받는지
   * @param dragPerSecond 연결마다 드래그 표시 프레임이 초당 몇 개씩 다시 차는지
   */
  public TierSessions(
      RoomBinding binding,
      @Value("${yris.tier.max-sessions-per-ip:0}") int maxSessionsPerIp, // [비공개] 운영 값은 공개 저장소에서 제외
      @Value("${yris.tier.drag.burst:0}") int dragBurst, // [비공개] 운영 값은 공개 저장소에서 제외
      @Value("${yris.tier.drag.per-second:0}") int dragPerSecond) { // [비공개] 운영 값은 공개 저장소에서 제외
    this.binding = binding;
    this.maxSessionsPerIp = maxSessionsPerIp;
    this.dragBurst = dragBurst;
    this.dragPerSecond = dragPerSecond;
  }

  /**
   * @param attributes STOMP 세션 속성
   * @return 티어표 엔드포인트로 들어온 세션인지
   */
  public static boolean isTier(Map<String, Object> attributes) {
    return attributes != null && Boolean.TRUE.equals(attributes.get(TIER_SESSION));
  }

  /**
   * 세션을 적는다. 같은 IP의 세션이 상한이면 적지 않는다. 이미 적은 세션이면(두 번째 CONNECT) 그대로 둔다.
   *
   * @return 적었으면(또는 이미 있으면) true
   */
  boolean register(TierSession session) {
    if (sessions.containsKey(session.sessionId())) {
      return true;
    }
    boolean[] admitted = {false};
    perIp.compute(
        ipKey(session.clientIp()),
        (ip, count) -> {
          int current = count == null ? 0 : count;
          if (current >= maxSessionsPerIp) {
            return count;
          }
          admitted[0] = true;
          return current + 1;
        });
    if (admitted[0]) {
      sessions.put(
          session.sessionId(),
          new Entry(session, new DragBudget(dragBurst, dragPerSecond, System.nanoTime())));
    }
    return admitted[0];
  }

  /**
   * @return 그 세션 — 티어표 세션이 아니거나 이미 끊겼으면 빈 값
   */
  public Optional<TierSession> session(String sessionId) {
    Entry entry = sessionId == null ? null : sessions.get(sessionId);
    return entry == null ? Optional.empty() : Optional.of(entry.session);
  }

  /**
   * 드래그 표시 프레임 하나를 보내도 되는지 — 연결마다 순간 {@code yris.tier.drag.burst}개, 초당 {@code
   * yris.tier.drag.per-second}개까지다. 넘친 프레임은 부르는 쪽이 알리지 않고 버린다.
   *
   * @return 표에 있는 세션이고 버킷에 토큰이 있으면 true
   */
  public boolean takeDragFrame(String sessionId) {
    Entry entry = sessionId == null ? null : sessions.get(sessionId);
    if (entry == null) {
      return false;
    }
    synchronized (entry) {
      return !entry.removed && entry.drag.take(System.nanoTime());
    }
  }

  /**
   * 구독을 적는다 — 티어표 토픽이면 그 티어표의 바인딩 참조를 잡는다.
   *
   * @param boardId 티어표 토픽이면 그 티어표, 개인 큐면 null
   */
  Subscribed subscribe(
      String sessionId, String subscriptionId, String destination, String boardId) {
    Entry entry = sessions.get(sessionId);
    if (entry == null) {
      return Subscribed.UNKNOWN;
    }
    synchronized (entry) {
      if (entry.removed) {
        return Subscribed.UNKNOWN;
      }
      String existing = entry.destinations.get(subscriptionId);
      if (existing != null) {
        return existing.equals(destination) ? Subscribed.OK : Subscribed.DUPLICATE;
      }
      if (entry.destinations.containsValue(destination)) {
        return Subscribed.DUPLICATE;
      }
      if (entry.destinations.size() >= MAX_SUBSCRIPTIONS) {
        return Subscribed.LIMIT;
      }
      entry.destinations.put(subscriptionId, destination);
      if (boardId != null) {
        entry.boards.put(subscriptionId, boardId);
        binding.acquire(boardId);
      }
      return Subscribed.OK;
    }
  }

  /** 구독 하나를 푼다 — 티어표 토픽이었으면 바인딩 참조를 놓는다. */
  void unsubscribe(String sessionId, String subscriptionId) {
    Entry entry = sessions.get(sessionId);
    if (entry == null || subscriptionId == null) {
      return;
    }
    synchronized (entry) {
      if (entry.removed) {
        return;
      }
      entry.destinations.remove(subscriptionId);
      String boardId = entry.boards.remove(subscriptionId);
      if (boardId != null) {
        binding.release(boardId);
      }
    }
  }

  /** 연결이 닫혔다 — 표에서 빼고 잡은 바인딩 참조를 모두 놓는다. 두 번 불려도 한 번이다. */
  void disconnect(String sessionId) {
    Entry entry = sessionId == null ? null : sessions.remove(sessionId);
    if (entry == null) {
      return;
    }
    synchronized (entry) {
      entry.removed = true;
      entry.boards.values().forEach(binding::release);
      entry.boards.clear();
      entry.destinations.clear();
    }
    perIp.computeIfPresent(
        ipKey(entry.session.clientIp()), (ip, count) -> count <= 1 ? null : count - 1);
  }

  /**
   * @return 그 구독 id가 그 목적지로 표에 있는지
   */
  boolean hasSubscription(String sessionId, String subscriptionId, String destination) {
    Entry entry = sessionId == null ? null : sessions.get(sessionId);
    if (entry == null) {
      return false;
    }
    synchronized (entry) {
      return destination != null && destination.equals(entry.destinations.get(subscriptionId));
    }
  }

  /**
   * @return 이 태스크에서 구독 중인 티어표 → 그 티어표를 구독한 세션 id
   */
  public Map<String, List<String>> boards() {
    Map<String, List<String>> boards = new HashMap<>();
    for (Entry entry : sessions.values()) {
      synchronized (entry) {
        for (String boardId : entry.boards.values()) {
          boards.computeIfAbsent(boardId, b -> new ArrayList<>()).add(entry.session.sessionId());
        }
      }
    }
    return boards;
  }

  /**
   * @return 표에 있는 세션 수
   */
  int count() {
    return sessions.size();
  }

  private static String ipKey(String clientIp) {
    return clientIp == null ? "" : clientIp;
  }
}
