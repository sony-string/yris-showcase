package com.yris.cowatch.room.service;

import com.yris.cowatch.common.record.RoomRecord;
import com.yris.cowatch.common.record.RoomRecordSubmitter;
import com.yris.cowatch.common.record.RoomRecordWriter;
import com.yris.cowatch.room.repository.RecordPendingRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 방 기록의 한 경로 — 전용 실행기·재시도·보류 목록·주기 반영·종료 드레인을 기록 종류와 무관하게 한 곳에 둔다. 반영할 SQL은 종류마다 등록된 작성기가 정한다.
 *
 * <p>쓰기가 실패하면 간격(기본 0.2초·1초·3초)을 두고 다시 시도하고, 그래도 실패하면 Redis 보류 목록에 넣고 WARN을 남긴다. 실행기가 기록을 거절하거나 작업이
 * 중단돼도 보류 목록에 넣는다. 주기 작업은 시작 때의 보류 목록 길이만큼 앞에서 지우지 않고 읽어 반영하고, RDS 쓰기에 성공한 건만 지운다 — 같은 건이 두 번 반영돼도
 * 작성기가 멱등이라 무해하다. 모르는 종류의 항목은 지우지 않고 ERROR를 남긴다.
 *
 * <p>실행기는 스프링 빈으로 두지 않는다 — 실행기 빈이 생기면 Boot 기본 작업 실행기가 물러나고, 빈 정리 단계의 종료 대기는 Redis가 이미 꺼진 뒤에 돈다. 대신
 * 이 빈이 끄는 순서를 웹 서버 정지보다 뒤, Redis 연결 종료보다 앞에 두고 {@link #stop()}에서 대기열을 비운다.
 *
 * <p>주기 반영도 공용 스케줄러에 올리지 않고 이 빈이 가진 스레드 하나에서 돌린다. 공용 스케줄러는 스레드가 하나뿐이고 WebSocket 브로커가 켜지면 브로커의 스케줄러가
 * 그 자리를 맡는다 — RDS 장애 중 반영 작업이 항목마다 수 초씩 그 스레드를 붙잡으면 같은 스케줄러에 걸린 하트비트가 밀려 연결이 끊긴다. 연결을 얻지 못하는 장애를
 * 만나면 그 회차는 거기서 끊는다 — 남은 항목도 같은 이유로 실패할 뿐이다.
 *
 * <p>실행기와 주기 스레드는 {@link #start()}에서 만들고 {@link #stop()}에서 닫는다. 멈췄다 다시 켜는 컨텍스트(테스트 컨텍스트의 일시
 * 정지·재개)에서도 다시 쓸 수 있고, 멈춘 동안에는 Redis·RDS를 건드리지 않는다. 멈춘 동안 들어온 기록은 보류 목록에 넣는다.
 */
@Slf4j
@Component
public class RoomRecordDispatcher implements RoomRecordSubmitter, SmartLifecycle {

  /** 웹 서버 정지 뒤, Redis 연결(0)을 끄기 전. 그 사이의 자리는 실시간 연결 정리가 쓴다. */
  static final int PHASE = WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE - 1024;

  /**
   * 멈출 때 중단된 기록 작업이 보류 목록에 넣기를 기다리는 한도. 응답 없는 DB에서 쓰기는 드라이버 소켓 읽기 제한(5초)과 취소 대기로 약 5.2초 뒤에 끊기므로 그보다
   * 길게 둔다 — 짧으면 쓰기가 끊기기 전에 Redis 연결이 꺼져 중단된 기록이 보류 목록에도 못 들어간다.
   */
  static final Duration PARK_GRACE = Duration.ofSeconds(6);

  /** 멈출 때 도는 반영 회차가 끝나기를 기다리는 한도. 못 끝낸 항목은 목록에 남아 잃지 않는다. */
  static final Duration FLUSH_GRACE = Duration.ofSeconds(2);

  /** 실행기가 비었는지 다시 보는 간격. */
  private static final Duration IDLE_POLL = Duration.ofMillis(20);

  private final Map<String, RoomRecordWriter<?>> writersByType = new HashMap<>();

  /** 종료 드레인이 보류 목록으로 넘긴 기록(대기 중이던 것·중단된 진행 중인 것)의 종류별 개수. 멈출 때마다 새로 센다. */
  private final Map<String, AtomicInteger> handedOver = new ConcurrentHashMap<>();

  private final Map<Class<?>, RoomRecordWriter<?>> writersByRecord = new HashMap<>();
  private final RecordPendingRepository pending;
  private final JsonMapper jsonMapper;
  private final List<Duration> retryDelays;
  private final Duration drainTimeout;
  private final Counter failed;
  private final RoomProperties.Record settings;
  private volatile ThreadPoolTaskExecutor executor;
  private volatile ScheduledExecutorService flusher;
  private volatile boolean running;

  /** 보류 반영 회차와 그 회차를 멈춰야 하는 일(초기화)이 겹치지 않게 한다. */
  private final ReentrantLock flushLock = new ReentrantLock();

  public RoomRecordDispatcher(
      List<RoomRecordWriter<?>> writers,
      RecordPendingRepository pending,
      JsonMapper jsonMapper,
      RoomProperties properties,
      MeterRegistry meters) {
    for (RoomRecordWriter<?> writer : writers) {
      if (writersByType.put(writer.type(), writer) != null) {
        throw new IllegalStateException("기록 종류가 겹칩니다: " + writer.type());
      }
      writersByRecord.put(writer.recordType(), writer);
    }
    this.pending = pending;
    this.jsonMapper = jsonMapper;
    this.retryDelays = List.copyOf(properties.record().retryDelays());
    this.drainTimeout = properties.record().drainTimeout();
    this.failed = meters.counter("yris.room.record.failed");
    this.settings = properties.record();
    // 대상 객체를 따로 넘겨 계측기가 이 빈을 약하게 잡게 한다 — 메서드 참조를 공급자로 넘기면 등록부가 빈을 강하게 잡아, 닫힌 컨텍스트가 이 한 줄로
    // 메모리에 남는다(테스트 컨텍스트 캐시가 밀어낸 컨텍스트가 치워지지 않는다).
    Gauge.builder("yris.room.record.pending", this, RoomRecordDispatcher::pendingLength)
        .register(meters);
  }

  @Override
  public void submit(RoomRecord record) {
    RoomRecordWriter<?> writer = writerFor(record);
    ThreadPoolTaskExecutor current = executor;
    if (!running || current == null) {
      log.warn("room record submitted while stopped — parked type={}", writer.type());
      park(writer, record);
      return;
    }
    try {
      current.execute(new RecordTask(writer, record));
    } catch (RejectedExecutionException e) {
      log.warn("room record rejected by executor — parked type={}", writer.type());
      park(writer, record);
    }
  }

  /**
   * 보류 목록을 반영한다 — 시작 때의 길이만큼만 본다. 멈춘 동안과 반영을 멈춰 둔 동안({@link #runWithFlushPaused})에는 아무것도 하지 않는다. 멈춰
   * 둔 스레드 자신이 불러도 마찬가지다.
   */
  public void flushPending() {
    // 잠금이 재진입이라 멈춰 둔 스레드 자신의 tryLock은 통과한다 — 그 경우를 따로 막는다.
    if (!running || flushLock.isHeldByCurrentThread() || !flushLock.tryLock()) {
      return;
    }
    try {
      flushRound();
    } finally {
      flushLock.unlock();
    }
  }

  /**
   * 보류 반영을 멈춘 채 {@code action}을 돌린다 — 도는 중인 반영 회차가 있으면 끝나기를 기다린다. 그동안 온 주기 반영 회차는 건너뛴다.
   *
   * @param action 반영과 겹치면 안 되는 일(대체 구현의 초기화)
   */
  public void runWithFlushPaused(Runnable action) {
    flushLock.lock();
    try {
      action.run();
    } finally {
      flushLock.unlock();
    }
  }

  /**
   * 기록 실행기가 빌 때까지(진행 중·대기 0) 기다린다. 재시도 간격을 기다리는 기록도 진행 중으로 센다.
   *
   * @param timeout 기다리는 한도
   * @return 한도 안에 비었는지
   */
  public boolean awaitIdle(Duration timeout) {
    ThreadPoolTaskExecutor current = executor;
    if (current == null) {
      return true;
    }
    ThreadPoolExecutor pool = current.getThreadPoolExecutor();
    long deadline = System.nanoTime() + timeout.toNanos();
    while (pool.getActiveCount() > 0 || !pool.getQueue().isEmpty()) {
      if (System.nanoTime() >= deadline) {
        return false;
      }
      try {
        Thread.sleep(IDLE_POLL.toMillis());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return true;
  }

  /**
   * 보류 목록에서 그 방들의 항목을 지운다.
   *
   * @param roomIds 방
   * @return 지운 항목 수
   */
  public int discardPending(Collection<String> roomIds) {
    int discarded = 0;
    for (String item : pending.peek(pending.length())) {
      JsonNode roomId;
      try {
        roomId = jsonMapper.readTree(item).get("roomId");
      } catch (RuntimeException e) {
        continue;
      }
      if (roomId != null && roomIds.contains(roomId.asString())) {
        pending.remove(item);
        discarded++;
      }
    }
    return discarded;
  }

  private void flushRound() {
    long length;
    List<String> items;
    try {
      length = pending.length();
      items = pending.peek(length);
    } catch (RuntimeException e) {
      log.error("room record pending list unreadable", e);
      return;
    }
    for (String item : items) {
      if (!running) {
        // 멈추는 중이다 — 남은 항목은 목록에 두고 다음 기동의 반영에 맡긴다.
        return;
      }
      if (!flushOne(item)) {
        log.warn("room record pending flush stopped — database unreachable");
        return;
      }
    }
  }

  /**
   * 항목 하나를 반영한다.
   *
   * @return 이 회차를 이어 가도 되는지 — 연결을 얻지 못하는 장애면 false
   */
  private boolean flushOne(String item) {
    JsonNode node;
    try {
      node = jsonMapper.readTree(item);
    } catch (RuntimeException e) {
      log.error("room record pending item unreadable — kept", e);
      return true;
    }
    JsonNode type = node.get("type");
    RoomRecordWriter<?> writer = type == null ? null : writersByType.get(type.asString());
    if (writer == null) {
      log.error(
          "room record pending item has no writer — kept type={}",
          type == null ? null : type.asString());
      return true;
    }
    try {
      ObjectNode fields = ((ObjectNode) node).deepCopy();
      fields.remove("type");
      writeWith(writer, jsonMapper.treeToValue(fields, writer.recordType()));
      pending.remove(item);
      return true;
    } catch (RuntimeException e) {
      log.warn(
          "room record pending flush failed — kept type={} cause={}", writer.type(), e.toString());
      return !unreachable(e);
    }
  }

  /** 연결 단계의 실패인지 — 연결을 얻지 못했으면 다음 항목도 같은 이유로 실패한다. */
  private static boolean unreachable(Throwable e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof DataAccessResourceFailureException
          || t instanceof CannotCreateTransactionException) {
        return true;
      }
    }
    return false;
  }

  @Override
  public void start() {
    executor = executor(settings);
    ScheduledExecutorService scheduler =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("room-record-flush").daemon().factory());
    long interval = settings.pendingFlushInterval().toMillis();
    running = true;
    scheduler.scheduleWithFixedDelay(this::flushSafely, interval, interval, TimeUnit.MILLISECONDS);
    flusher = scheduler;
  }

  /**
   * 주기 작업 — 무엇이 새든 스케줄러가 뒤 회차를 조용히 멈추지 않게 여기서 잡아 남긴다. JVM 자체가 위험한 오류({@link VirtualMachineError})만
   * 남긴 뒤 다시 던진다.
   */
  private void flushSafely() {
    try {
      flushPending();
    } catch (Throwable e) {
      log.error("room record pending flush crashed", e);
      if (e instanceof VirtualMachineError fatal) {
        throw fatal;
      }
    }
  }

  /**
   * 종료 드레인 — 대기열을 드레인 한도만큼 비우고, 남은 기록을 보류 목록으로 옮긴다. 중단된 진행 중 작업은 스스로 보류 목록에 넣는다. 넘긴 것이 있으면 그 개수를
   * WARN 한 줄로 남긴다.
   */
  @Override
  public void stop() {
    running = false;
    ScheduledExecutorService scheduler = flusher;
    if (scheduler != null) {
      // 도는 중인 반영 회차는 다음 항목 앞에서 멈춘다(쓰는 중인 항목은 끝까지 둔다). 남은 항목은 목록에 그대로 있다 — 지우지 않고 읽기 때문이다.
      // 그 회차가 Redis가 꺼지기 전에 끝나게 기다린다.
      scheduler.shutdown();
      awaitQuietly(scheduler, FLUSH_GRACE);
    }
    ThreadPoolTaskExecutor current = executor;
    if (current == null) {
      return;
    }
    ThreadPoolExecutor pool = current.getThreadPoolExecutor();
    handedOver.clear();
    pool.shutdown();
    try {
      pool.awaitTermination(drainTimeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    for (Runnable left : pool.shutdownNow()) {
      if (left instanceof RecordTask task && park(task.writer, task.record)) {
        countHandedOver(task.writer);
      }
    }
    // 중단된 진행 중 작업이 스스로 보류 목록에 넣을 때까지 잠깐 기다린다 — 이 빈이 멈춘 뒤에는 Redis 연결이 꺼진다.
    awaitQuietly(pool, PARK_GRACE);
    logHandedOver();
  }

  private void countHandedOver(RoomRecordWriter<?> writer) {
    handedOver.computeIfAbsent(writer.type(), type -> new AtomicInteger()).incrementAndGet();
  }

  /**
   * 드레인이 보류 목록으로 넘긴 개수와 종류별 개수를 WARN 한 줄로 남긴다 — 운영에서 보류 목록에 쌓인 기록이 어디서 왔는지 이것으로 짚는다. 사용자·방 ID는 싣지
   * 않는다. 넘긴 것이 없으면 남기지 않는다.
   */
  private void logHandedOver() {
    Map<String, Integer> byType = new TreeMap<>();
    handedOver.forEach((type, count) -> byType.put(type, count.get()));
    int total = byType.values().stream().mapToInt(Integer::intValue).sum();
    if (total == 0) {
      return;
    }
    log.atWarn()
        .setMessage("room.record.drain")
        .addKeyValue("parked", total)
        .addKeyValue("byType", byType)
        .log();
  }

  private static void awaitQuietly(ExecutorService pool, Duration timeout) {
    try {
      pool.awaitTermination(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return PHASE;
  }

  private RoomRecordWriter<?> writerFor(RoomRecord record) {
    RoomRecordWriter<?> writer = writersByRecord.get(record.getClass());
    if (writer == null) {
      throw new IllegalArgumentException("no writer for " + record.getClass().getName());
    }
    return writer;
  }

  @SuppressWarnings("unchecked")
  private static <R extends RoomRecord> void writeWith(RoomRecordWriter<R> writer, Object record) {
    writer.write((R) record);
  }

  /**
   * 보류 목록에 넣는다. Redis마저 실패하면 ERROR를 남기고 버린다 — 더 둘 곳이 없다.
   *
   * @return 넣었는지
   */
  private boolean park(RoomRecordWriter<?> writer, RoomRecord record) {
    try {
      ObjectNode node = jsonMapper.valueToTree(record);
      ObjectNode withType = jsonMapper.createObjectNode().put("type", writer.type());
      withType.setAll(node);
      pending.push(jsonMapper.writeValueAsString(withType));
      return true;
    } catch (RuntimeException e) {
      log.error("room record lost — pending list unavailable type={}", writer.type(), e);
      return false;
    }
  }

  private double pendingLength() {
    try {
      return pending.length();
    } catch (RuntimeException e) {
      return Double.NaN;
    }
  }

  private static ThreadPoolTaskExecutor executor(RoomProperties.Record settings) {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(settings.maxThreads());
    executor.setMaxPoolSize(settings.maxThreads());
    executor.setQueueCapacity(settings.queueCapacity());
    executor.setKeepAliveSeconds((int) settings.keepAlive().toSeconds());
    executor.setAllowCoreThreadTimeOut(true);
    executor.setAcceptTasksAfterContextClose(true);
    executor.setThreadNamePrefix("room-record-");
    executor.initialize();
    return executor;
  }

  /** 기록 하나 — 실행기에 기록 객체째 넘겨, 종료 때 대기열에서 꺼낸 작업을 기록으로 되돌릴 수 있게 한다. */
  private final class RecordTask implements Runnable {

    /**
     * 중단된 작업을 보류 목록에 넣는다. 중단 표시는 지운 채로 쓴다 — 표시가 남아 있으면 Redis 호출이 기다리는 도중 중단으로 끝나 기록을 잃는다. 넣은 뒤 표시를
     * 되살린다.
     */
    private void parkInterrupted() {
      if (park(writer, record)) {
        countHandedOver(writer);
      }
      Thread.currentThread().interrupt();
    }

    private final RoomRecordWriter<?> writer;
    private final RoomRecord record;

    private RecordTask(RoomRecordWriter<?> writer, RoomRecord record) {
      this.writer = writer;
      this.record = record;
    }

    @Override
    public void run() {
      for (int attempt = 0; ; attempt++) {
        try {
          writeWith(writer, record);
          return;
        } catch (RuntimeException e) {
          if (Thread.interrupted()) {
            parkInterrupted();
            return;
          }
          if (attempt >= retryDelays.size()) {
            failed.increment();
            log.warn(
                "room record write failed after retries — parked type={} cause={}",
                writer.type(),
                e.toString());
            park(writer, record);
            return;
          }
        }
        try {
          Thread.sleep(retryDelays.get(attempt).toMillis());
        } catch (InterruptedException e) {
          parkInterrupted();
          return;
        }
      }
    }
  }
}
