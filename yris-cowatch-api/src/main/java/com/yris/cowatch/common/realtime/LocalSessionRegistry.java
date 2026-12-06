package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.usage.UsageContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Component;

/**
 * 이 서버의 연결 표 — connectionId → 사용자·연결 시각·연결 종류·연결 잠금·(방 → 구독 id → 목적지·등록 확인 여부), 방별 색인, 사용자별 연결.
 *
 * <p>로컬 구독 표이자 전송 검사·제어 명령·감사·나눠 닫기의 대상이다. 짝(연결, 방)과 구독 id를 바꾸는 일은 그 연결의 잠금을 잡은 쪽만 한다. 조회는 동시 맵을 잠금
 * 없이 읽는다 — 훅 안에서 불러도 교착이 없다.
 *
 * <p>{@link #instanceId()}는 기동마다 새로 정하는 이 서버의 이름이다(서버 간 브리지 큐 이름과 공유).
 */
@Component
public class LocalSessionRegistry {

  private final String instanceId = newInstanceId();
  private final Map<String, Connection> connections = new ConcurrentHashMap<>();
  private final Map<String, Set<String>> byRoom = new ConcurrentHashMap<>();
  private final Map<UUID, Set<String>> byUser = new ConcurrentHashMap<>();
  private final AtomicLong sequence = new AtomicLong();

  private static final Comparator<Connection> BY_CONNECTED_AT =
      Comparator.comparing(Connection::connectedAt).thenComparingLong(c -> c.sequence);

  /** 등록 확인 순번 — 서버 전역 단조 증가. 종료 방송 직전 값과 견줘 「방송 전에 브로커에 있었는가」를 가린다. */
  private final AtomicLong confirmations = new AtomicLong();

  /** {@code cw-} + 무작위 UUID의 하이픈 뺀 앞 12자(소문자 16진). */
  static String newInstanceId() {
    return "cw-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
  }

  /** 한 연결. */
  public static final class Connection {

    private final String connectionId;
    private final UUID userId;
    private final Instant connectedAt;
    private final boolean chatOnly;
    private final boolean guest;
    private final UsageContext usage;
    private final long sequence;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, Map<String, Subscription>> rooms = new ConcurrentHashMap<>();
    private final Map<String, String> roomBySubscription = new ConcurrentHashMap<>();

    /** 개인 큐 목적지 → 구독 id — 개인 큐마다 구독 하나. */
    private final Map<String, String> userQueues = new ConcurrentHashMap<>();

    private volatile boolean evicted;
    private volatile boolean removed;

    Connection(
        String connectionId,
        UUID userId,
        Instant connectedAt,
        boolean chatOnly,
        boolean guest,
        UsageContext usage,
        long sequence) {
      this.connectionId = connectionId;
      this.userId = userId;
      this.connectedAt = connectedAt;
      this.chatOnly = chatOnly;
      this.guest = guest;
      this.usage = usage;
      this.sequence = sequence;
    }

    public String connectionId() {
      return connectionId;
    }

    public UUID userId() {
      return userId;
    }

    public Instant connectedAt() {
      return connectedAt;
    }

    /**
     * @return 채팅 전용 연결(웹에서 연 연결)인지 — 아니면 확장 연결이다. 연결이 닫힐 때까지 바뀌지 않는다
     */
    public boolean chatOnly() {
      return chatOnly;
    }

    /**
     * @return CONNECT 때 정한 이용 사건 기록 문맥 — 연결이 닫힐 때까지 바뀌지 않는다
     */
    public UsageContext usage() {
      return usage;
    }

    /**
     * @return 비회원 토큰의 연결인지 — CONNECT 때 비회원 키로 검증한 토큰이면 참이다. 세션 속성과 무관하게 검증 결과를 그대로 싣는다. 연결이 닫힐 때까지
     *     바뀌지 않는다
     */
    public boolean guest() {
      return guest;
    }

    ReentrantLock lock() {
      return lock;
    }

    boolean removed() {
      return removed;
    }
  }

  /** 방 목적지 구독 하나. */
  static final class Subscription {

    final String destination;

    /** 등록 확인 순번 — 0이면 아직 확인 전. */
    volatile long confirmedAt;

    Subscription(String destination) {
      this.destination = destination;
    }

    boolean confirmed() {
      return confirmedAt != 0;
    }

    /**
     * @param mark 방송 직전에 잡은 {@link #confirmationMark()}
     * @return 그 방송 전에 등록 확인됐는지 — 방송 뒤에 확인된 구독은 그 방송을 받지 못했다
     */
    boolean confirmedBefore(long mark) {
      long at = confirmedAt;
      return at != 0 && at <= mark;
    }
  }

  /**
   * (연결, 방) 한 쌍.
   *
   * @param connectionId 연결
   * @param userId 연결의 사용자
   * @param roomId 방
   */
  public record Pair(String connectionId, UUID userId, String roomId) {}

  /**
   * 구독 id 하나를 뺀 결과.
   *
   * @param roomId 그 구독의 방
   * @param pairRemoved 그 방의 마지막 목적지여서 짝도 빠졌는지
   */
  record RemovedSubscription(String roomId, boolean pairRemoved) {}

  /**
   * @return 이 서버의 이름({@code ^cw-[0-9a-f]{12}$}), 기동마다 새 값
   */
  public String instanceId() {
    return instanceId;
  }

  /**
   * @return 그 연결
   */
  public Optional<Connection> connection(String connectionId) {
    return Optional.ofNullable(connections.get(connectionId));
  }

  /**
   * @return 지금 연결 목록
   */
  public Collection<Connection> connections() {
    return List.copyOf(connections.values());
  }

  /**
   * @return 그 방 짝이 있는 연결
   */
  public List<Connection> connectionsInRoom(String roomId) {
    return ids(byRoom.get(roomId));
  }

  /**
   * @return 그 사용자의 연결(연결 시각 순)
   */
  public List<Connection> connectionsOf(UUID userId) {
    List<Connection> list = ids(byUser.get(userId));
    list.sort(BY_CONNECTED_AT);
    return list;
  }

  /**
   * @return 지금 (연결, 방) 쌍 전부의 스냅샷
   */
  public List<Pair> pairs() {
    List<Pair> pairs = new ArrayList<>();
    connections
        .values()
        .forEach(
            c -> c.rooms.keySet().forEach(r -> pairs.add(new Pair(c.connectionId, c.userId, r))));
    return pairs;
  }

  /**
   * @return 그 연결이 그 방을 구독 중인지
   */
  public boolean hasPair(String connectionId, String roomId) {
    Connection connection = connections.get(connectionId);
    return connection != null && connection.rooms.containsKey(roomId);
  }

  /**
   * @return 그 연결이 구독 중인 방 수
   */
  public int roomCount(String connectionId) {
    Connection connection = connections.get(connectionId);
    return connection == null ? 0 : connection.rooms.size();
  }

  Connection register(
      String connectionId,
      UUID userId,
      Instant connectedAt,
      boolean chatOnly,
      boolean guest,
      UsageContext usage) {
    Connection connection =
        new Connection(
            connectionId, userId, connectedAt, chatOnly, guest, usage, sequence.incrementAndGet());
    connections.put(connectionId, connection);
    index(byUser, userId, connectionId);
    return connection;
  }

  /**
   * 그 사용자 연결이 상한을 넘으면 가장 이른 것부터 내보낼 대상으로 표시한다. 사용자별 목록의 그 사용자 칸을 원자적으로 갱신하는 안에서 판정해, 동시 접속이어도 대상이
   * 겹치지 않는다(따로 사용자 잠금을 두면 마지막 연결이 빠져도 잠금이 남아 쌓인다).
   *
   * @return 이번에 표시한 연결
   */
  List<String> evictBeyond(UUID userId, int limit) {
    List<String> victims = new ArrayList<>();
    byUser.computeIfPresent(
        userId,
        (u, ids) -> {
          List<Connection> alive =
              new ArrayList<>(ids(ids).stream().filter(c -> !c.evicted).toList());
          alive.sort(BY_CONNECTED_AT);
          while (alive.size() > limit) {
            Connection earliest = alive.removeFirst();
            earliest.evicted = true;
            victims.add(earliest.connectionId);
          }
          return ids;
        });
    return victims;
  }

  /**
   * @return 사용자별 상태를 가진 사용자 수 — 연결이 모두 빠진 사용자는 남지 않는다
   */
  int userStateCount() {
    return byUser.size();
  }

  /**
   * @return 그 방 짝에 같은 목적지를 다른 구독 id로 이미 구독 중인지
   */
  boolean subscribedElsewhere(
      Connection connection, String roomId, String subscriptionId, String destination) {
    Map<String, Subscription> subscriptions = connection.rooms.get(roomId);
    if (subscriptions == null) {
      return false;
    }
    return subscriptions.entrySet().stream()
        .anyMatch(
            e ->
                !e.getKey().equals(subscriptionId) && e.getValue().destination.equals(destination));
  }

  /**
   * 그 구독 id를 이 연결이 다른 목적지로 이미 쓰고 있는지 — 다른 방, 같은 방의 다른 목적지, 다른 개인 큐 모두. 같은 목적지면 false(대체다). 연결 잠금을
   * 잡고 부른다.
   *
   * <p>스프링 단순 브로커는 같은 구독 id로 온 새 목적지를 목적지 캐시에만 올리고 세션 기록에는 옛 목적지를 남긴다. 그 캐시 항목은 구독 해지·세션 종료 때 세션
   * 기록을 기준으로 지우므로 남는다 — 방송이 새어 나간 수만큼 복제되고 메모리가 는다.
   */
  boolean subscriptionIdInUseElsewhere(
      Connection connection, String subscriptionId, String destination) {
    String roomId = connection.roomBySubscription.get(subscriptionId);
    if (roomId != null) {
      Map<String, Subscription> subscriptions = connection.rooms.get(roomId);
      Subscription subscription = subscriptions == null ? null : subscriptions.get(subscriptionId);
      return subscription == null || !subscription.destination.equals(destination);
    }
    return connection.userQueues.entrySet().stream()
        .anyMatch(e -> e.getValue().equals(subscriptionId) && !e.getKey().equals(destination));
  }

  /**
   * 개인 큐 구독을 적는다. 연결 잠금을 잡고 부른다.
   *
   * @return 그 개인 큐를 다른 구독 id로 이미 구독 중이면 false(적지 않는다)
   */
  boolean addUserQueue(Connection connection, String destination, String subscriptionId) {
    String existing = connection.userQueues.putIfAbsent(destination, subscriptionId);
    return existing == null || existing.equals(subscriptionId);
  }

  /** 그 구독 id의 개인 큐 구독을 지운다. 연결 잠금을 잡고 부른다. */
  void removeUserQueue(Connection connection, String subscriptionId) {
    connection.userQueues.values().removeIf(subscriptionId::equals);
  }

  /** 그 방 짝이 없던 연결에 구독 id를 더하면 true — 짝이 새로 생겼다. 연결 잠금을 잡고 부른다. */
  boolean addSubscription(
      Connection connection, String roomId, String subscriptionId, String destination) {
    boolean created = !connection.rooms.containsKey(roomId);
    connection
        .rooms
        .computeIfAbsent(roomId, r -> new ConcurrentHashMap<>())
        .put(subscriptionId, new Subscription(destination));
    connection.roomBySubscription.put(subscriptionId, roomId);
    if (created) {
      index(byRoom, roomId, connection.connectionId);
    }
    return created;
  }

  /**
   * 구독 id 하나를 뺀다. 연결 잠금을 잡고 부른다.
   *
   * @return 모르는 구독 id면 null
   */
  RemovedSubscription removeSubscription(Connection connection, String subscriptionId) {
    String roomId = connection.roomBySubscription.remove(subscriptionId);
    if (roomId == null) {
      return null;
    }
    Map<String, Subscription> subscriptions = connection.rooms.get(roomId);
    if (subscriptions == null) {
      return new RemovedSubscription(roomId, false);
    }
    subscriptions.remove(subscriptionId);
    if (!subscriptions.isEmpty()) {
      return new RemovedSubscription(roomId, false);
    }
    connection.rooms.remove(roomId);
    unindexRoom(connection, roomId);
    return new RemovedSubscription(roomId, true);
  }

  /**
   * 그 방 짝을 통째로 뺀다 — 뺀 쪽만 해제 훅·{@code release}를 부른다. 연결 잠금을 잡고 부른다.
   *
   * @return 뺀 구독(구독 id → 목적지·등록 확인). 짝이 없었으면 null
   */
  Map<String, Subscription> removePair(Connection connection, String roomId) {
    Map<String, Subscription> removed = connection.rooms.remove(roomId);
    if (removed == null) {
      return null;
    }
    removed.keySet().forEach(connection.roomBySubscription::remove);
    unindexRoom(connection, roomId);
    return new LinkedHashMap<>(removed);
  }

  /**
   * 연결을 표에서 뺀다 — 뺀 쪽만 끊김 훅·{@code release}를 부른다. 연결 잠금을 잡고 부른다.
   *
   * @return 구독 중이던 방. 이미 빠진 연결이면 null
   */
  Set<String> unregister(Connection connection) {
    if (connection.removed) {
      return null;
    }
    connection.removed = true;
    connections.remove(connection.connectionId, connection);
    unindex(byUser, connection.userId, connection.connectionId);
    Set<String> rooms = Set.copyOf(connection.rooms.keySet());
    rooms.forEach(roomId -> unindexRoom(connection, roomId));
    connection.rooms.clear();
    connection.roomBySubscription.clear();
    connection.userQueues.clear();
    return rooms;
  }

  /**
   * @return 그 구독 id가 그 목적지로 로컬 표에 있는지
   */
  boolean hasSubscription(Connection connection, String subscriptionId, String destination) {
    String roomId = connection.roomBySubscription.get(subscriptionId);
    if (roomId == null) {
      return false;
    }
    Map<String, Subscription> subscriptions = connection.rooms.get(roomId);
    Subscription subscription = subscriptions == null ? null : subscriptions.get(subscriptionId);
    return subscription != null && subscription.destination.equals(destination);
  }

  /** 단순 브로커가 그 구독을 올렸다 — 서버 전역 순번을 찍는다. */
  void markConfirmed(Connection connection, String subscriptionId) {
    String roomId = connection.roomBySubscription.get(subscriptionId);
    Map<String, Subscription> subscriptions = roomId == null ? null : connection.rooms.get(roomId);
    Subscription subscription = subscriptions == null ? null : subscriptions.get(subscriptionId);
    if (subscription != null) {
      subscription.confirmedAt = confirmations.incrementAndGet();
    }
  }

  /**
   * @return 지금까지 찍은 등록 확인 순번 — 이 값 이하로 확인된 구독은 이 값을 읽기 전에 브로커에 올라 있었다
   */
  long confirmationMark() {
    return confirmations.get();
  }

  private void unindexRoom(Connection connection, String roomId) {
    unindex(byRoom, roomId, connection.connectionId);
  }

  /** 색인에 더한다 — 키 단위로 원자적이라 빈 집합을 지우는 쪽과 겹쳐도 잃지 않는다. */
  private static <K> void index(Map<K, Set<String>> index, K key, String connectionId) {
    index.compute(
        key,
        (k, set) -> {
          Set<String> members = set == null ? ConcurrentHashMap.newKeySet() : set;
          members.add(connectionId);
          return members;
        });
  }

  private static <K> void unindex(Map<K, Set<String>> index, K key, String connectionId) {
    index.computeIfPresent(
        key,
        (k, set) -> {
          set.remove(connectionId);
          return set.isEmpty() ? null : set;
        });
  }

  private List<Connection> ids(Set<String> ids) {
    List<Connection> list = new ArrayList<>();
    if (ids != null) {
      for (String id : ids) {
        Connection connection = connections.get(id);
        if (connection != null) {
          list.add(connection);
        }
      }
    }
    return list;
  }
}
