package com.yris.cowatch.common.realtime;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

/**
 * 방 구독 순간 장애의 재시도 대기 — (세션, 구독 id)당 하나. 같은 구독 id의 UNSUBSCRIBE·새 SUBSCRIBE·세션 종료가 취소한다.
 *
 * <p>때가 되면 타이머 스레드가 다시 넣기를 전용 재투입 실행기({@code realtime-subscribe-retry})에 맡긴다. 다시 넣은 SUBSCRIBE의 판정은
 * 넣은 스레드에서 Redis를 기다리므로, 인바운드 공용 실행기에 맡기면 Redis 장애 때 모든 방의 SEND·UNSUBSCRIBE 처리가 밀린다. 맡기기 직전에 이 서버의
 * 구독 처리에서 방금(창 안) 순간 장애가 났으면 그 시도를 건너뛰고 다음 간격으로 예약한다. 실행기 대기열이 차 있어도 같다.
 *
 * <p>다시 넣는 메시지는 원 메시지에 서버 전용 헤더 {@link #TOKEN}을 붙인 것이다 — 네이티브 헤더가 아니라 클라이언트가 싣지 못한다. 수신 속도는 이 헤더가
 * 있는 프레임을 세지 않는다.
 */
@Component
public class SubscribeRetries implements SmartLifecycle {

  /** 재투입 표시 헤더. */
  public static final String TOKEN = "yrisRetryToken";

  /**
   * 대기 키.
   *
   * @param sessionId 세션
   * @param subscriptionId 구독 id
   */
  record Key(String sessionId, String subscriptionId) {}

  /** 대기 하나. */
  static final class Wait {

    final String token;
    final Message<?> message;
    final int attempt;
    final long lastFailureNanos;
    volatile ScheduledFuture<?> future;

    Wait(String token, Message<?> message, int attempt, long lastFailureNanos) {
      this.token = token;
      this.message = message;
      this.attempt = attempt;
      this.lastFailureNanos = lastFailureNanos;
    }
  }

  private final Map<Key, Wait> waits = new ConcurrentHashMap<>();
  private final Map<String, Set<Key>> bySession = new ConcurrentHashMap<>();
  private final RealtimeTimer timer;
  private final RealtimeProperties.SubscribeRetry settings;
  private final RetryBackoff backoff;
  private final MessageChannel clientInboundChannel;
  private final LongSupplier nanoTime;
  private volatile long lastTransientFailureNanos = Long.MIN_VALUE;
  private volatile ThreadPoolExecutor reinjector;

  @org.springframework.beans.factory.annotation.Autowired
  public SubscribeRetries(
      RealtimeTimer timer,
      RealtimeProperties properties,
      @Lazy @Qualifier("clientInboundChannel") MessageChannel clientInboundChannel,
      MeterRegistry meters) {
    this(
        timer,
        properties.subscribeRetry(),
        new RetryBackoff(
            properties.subscribeRetry().intervals(),
            properties.subscribeRetry().maxInterval(),
            properties.subscribeRetry().jitter(),
            () -> ThreadLocalRandom.current().nextDouble()),
        clientInboundChannel,
        System::nanoTime,
        meters);
  }

  SubscribeRetries(
      RealtimeTimer timer,
      RealtimeProperties.SubscribeRetry settings,
      RetryBackoff backoff,
      MessageChannel clientInboundChannel,
      LongSupplier nanoTime,
      MeterRegistry meters) {
    this.timer = timer;
    this.settings = settings;
    this.backoff = backoff;
    this.clientInboundChannel = clientInboundChannel;
    this.nanoTime = nanoTime;
    meters.gauge(RealtimeMetrics.PREFIX + "subscribe.retry.pending", waits, Map::size);
  }

  /** 이 서버의 구독 처리에서 순간 장애가 났다. */
  void noteTransientFailure() {
    lastTransientFailureNanos = nanoTime.getAsLong();
  }

  /**
   * 대기를 건다. 연결 잠금을 잡고 부른다.
   *
   * @param message 원 SUBSCRIBE(재투입 표시는 떼고 둔다)
   * @param attempt 지금까지 실패한 재시도 수(첫 시도 실패면 0)
   * @return 걸었으면 true, 상한을 넘었거나 멈춘 동안이면 false
   */
  boolean schedule(String sessionId, String subscriptionId, Message<?> message, int attempt) {
    Key key = new Key(sessionId, subscriptionId);
    cancel(sessionId, subscriptionId);
    Set<Key> keys = bySession.computeIfAbsent(sessionId, s -> ConcurrentHashMap.newKeySet());
    if (keys.size() >= settings.maxPendingPerConnection()
        || waits.size() >= settings.maxPending()) {
      return false;
    }
    Wait wait =
        new Wait(
            UUID.randomUUID().toString(), withoutToken(message), attempt, nanoTime.getAsLong());
    waits.put(key, wait);
    keys.add(key);
    if (!arm(key, wait, backoff.delay(attempt))) {
      remove(key, wait);
      return false;
    }
    return true;
  }

  /**
   * 재투입 표시를 대기와 대조한다. 같으면 대기를 지우고 그 대기를 돌려준다. 연결 잠금을 잡고 부른다.
   *
   * @return 취소됐거나 다른 대기의 표시면 null
   */
  Wait consume(String sessionId, String subscriptionId, String token) {
    Key key = new Key(sessionId, subscriptionId);
    Wait wait = waits.get(key);
    if (wait == null || !wait.token.equals(token)) {
      return null;
    }
    remove(key, wait);
    return wait;
  }

  /** 그 구독 id의 대기를 지운다. */
  void cancel(String sessionId, String subscriptionId) {
    Key key = new Key(sessionId, subscriptionId);
    Wait wait = waits.get(key);
    if (wait != null) {
      remove(key, wait);
    }
  }

  /** 세션의 대기를 모두 지운다. */
  void cancelSession(String sessionId) {
    Set<Key> keys = bySession.remove(sessionId);
    if (keys != null) {
      keys.forEach(
          key -> {
            Wait wait = waits.remove(key);
            if (wait != null && wait.future != null) {
              wait.future.cancel(false);
            }
          });
    }
  }

  /**
   * @return 서버 전체 대기 수
   */
  int pending() {
    return waits.size();
  }

  private boolean arm(Key key, Wait wait, Duration delay) {
    ScheduledFuture<?> future = timer.schedule(() -> fire(key, wait), delay);
    wait.future = future;
    return future != null;
  }

  /** 타이머 스레드 — 미룰지 정하고, 아니면 재투입 실행기에 맡긴다. */
  private void fire(Key key, Wait wait) {
    if (waits.get(key) != wait) {
      return;
    }
    long now = nanoTime.getAsLong();
    long recent = lastTransientFailureNanos;
    boolean justFailed =
        recent > wait.lastFailureNanos && now - recent < settings.deferAfterFailure().toNanos();
    ThreadPoolExecutor current = reinjector;
    if (!justFailed && current != null) {
      Message<?> retry =
          MessageBuilder.fromMessage(wait.message).setHeader(TOKEN, wait.token).build();
      try {
        current.execute(() -> clientInboundChannel.send(retry));
        return;
      } catch (RejectedExecutionException e) {
        // 대기열이 찼다 — 다음 간격으로 미룬다.
      }
    }
    Wait deferred = new Wait(wait.token, wait.message, wait.attempt + 1, wait.lastFailureNanos);
    if (waits.replace(key, wait, deferred)
        && !arm(key, deferred, backoff.delay(deferred.attempt))) {
      remove(key, deferred);
    }
  }

  private void remove(Key key, Wait wait) {
    if (waits.remove(key, wait)) {
      if (wait.future != null) {
        wait.future.cancel(false);
      }
      Set<Key> keys = bySession.get(key.sessionId());
      if (keys != null) {
        keys.remove(key);
      }
    }
  }

  private static Message<?> withoutToken(Message<?> message) {
    if (message.getHeaders().get(TOKEN) == null) {
      return message;
    }
    return MessageBuilder.fromMessage(message).removeHeader(TOKEN).build();
  }

  @Override
  public void start() {
    reinjector =
        new ThreadPoolExecutor(
            settings.threads(),
            settings.threads(),
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(settings.queueCapacity()),
            Thread.ofPlatform().name("realtime-subscribe-retry-", 1).daemon().factory());
  }

  @Override
  public void stop() {
    ThreadPoolExecutor current = reinjector;
    reinjector = null;
    if (current != null) {
      current.shutdownNow();
    }
    waits.keySet().forEach(key -> cancel(key.sessionId(), key.subscriptionId()));
  }

  @Override
  public boolean isRunning() {
    return reinjector != null;
  }

  @Override
  public int getPhase() {
    return RealtimeLifecycle.EXECUTORS;
  }
}
