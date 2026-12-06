package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.EpisodeLink;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.event.LocalRoomEventBus;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.common.syncstate.EpisodeChanged;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.room.service.RoomAccessImpl;
import com.yris.cowatch.sync.repository.SyncOpArgs;
import com.yris.cowatch.sync.repository.SyncReadResult;
import com.yris.cowatch.sync.repository.SyncRedisRepository;
import com.yris.cowatch.sync.repository.SyncScriptResult;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.EventListener;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 동기화 통합 테스트의 가짜·관측 자리(SPEC §4 「통합」) — 모두 기본은 실제 구현을 그대로 부르고, 테스트가 필요할 때만 실패·지연·기록을 켠다.
 *
 * <ul>
 *   <li>작품 조회: SPEC 고정 데이터 A1·A2(영상 ID = {@code "8100"} + 회차 ID). 실패·빈 값·A1′·지연 걸이를 켤 수 있다
 *   <li>방 접근: 실제 방 도메인을 부르되 방 찾기·방장 확인·방장 버전 횟수를 세고, 방 찾기 결과를 바꾸거나 방을 「끝난 방」으로 답하게 할 수 있다
 *   <li>방송: 실제 로컬 버스로 넘기면서 잡아 둔다
 *   <li>저장소: {@code sync-op} 한 번을 「실행 뒤 시간 초과」·「실행 전 시간 초과」·「스크립트 오류」로 바꾸거나, 실행 앞에 걸이를 끼울 수 있다
 *   <li>상태 제공: {@code stub}의 고정 구현 대신 실제 Redis 구현({@code @Primary})
 *   <li>부하: {@code stub}에는 브리지가 없어 그 게이지 {@code yris.bridge.publish.queue}를 값을 바꿀 수 있게 직접 올린다
 * </ul>
 */
@TestConfiguration(proxyBeanMethods = false)
class SyncTestBeans {

  /** 방송·사건이 일어난 차례 — 둘을 섞어 순서를 본다. */
  static final AtomicLong SEQUENCE = new AtomicLong();

  @Bean
  @Primary
  TestCatalog syncTestCatalog() {
    return new TestCatalog();
  }

  @Bean
  @Primary
  SpyRoomAccess syncSpyRoomAccess(RoomAccessImpl delegate) {
    return new SpyRoomAccess(delegate);
  }

  @Bean
  @Primary
  CapturingBus syncCapturingBus(LocalRoomEventBus delegate) {
    return new CapturingBus(delegate);
  }

  @Bean
  @Primary
  FlakySyncRepository syncFlakyRepository(StringRedisTemplate redis) {
    return new FlakySyncRepository(redis);
  }

  @Bean
  EventRecorder syncEventRecorder() {
    return new EventRecorder();
  }

  /** 브리지 발행 대기열 게이지 — {@code stub}에는 브리지가 없어 테스트가 값을 정한다. */
  @Bean
  QueueGauge syncQueueGauge(MeterRegistry meters) {
    QueueGauge gauge = new QueueGauge();
    Gauge.builder(SyncLoadMonitor.QUEUE_GAUGE, gauge, QueueGauge::read).register(meters);
    return gauge;
  }

  /**
   * 상태 제공 — {@code stub} 프로파일의 고정 구현 대신 실제 Redis 구현을 받는다(SD-18). 그 구현은 {@code stub} 밖 프로파일의 빈이라 여기서
   * 직접 올린다.
   */
  @Bean
  @Primary
  RedisSyncStateProvider syncRedisStateProvider(
      SyncRedisRepository repository, JsonMapper json, SyncProperties properties) {
    return new RedisSyncStateProvider(repository, json, properties);
  }

  /**
   * SPEC 고정 작품 — A1 = 17(4127~4138, 시즌 2 1~12화), A2 = 23(2301~2303, 시즌 1 1~3화). A1은 넷플릭스(영상 {@code
   * "8100"} + 회차 ID, 1,560초)와 TVING(영상 {@code E} + 3,278,305 + 화 9자리, 1,446초)·쿠팡플레이({@link
   * StubFixtures#a1CoupangPlayVideoId}, 1,440초, #66) 링크가 있고 A2는 넷플릭스만 있다(SPEC-FDH-409-cowatch-api
   * §3.10).
   */
  static class TestCatalog implements CatalogClient {

    final List<String> threads = new CopyOnWriteArrayList<>();
    final AtomicInteger calls = new AtomicInteger();
    volatile RuntimeException failure;
    volatile Set<Long> empty = Set.of();
    volatile boolean a1Prime;
    volatile boolean a2ZeroRuntime;
    volatile Runnable hook;

    /** A1에서 링크 없음(MISSING)으로 줄 회차. */
    volatile Set<Long> a1Missing = Set.of();

    /** A1 목록에서 뺄 회차. */
    volatile Set<Long> a1Absent = Set.of();

    /** A1에서 TVING 링크만 뺄 회차 — {@code Set.of(4131L)}이면 A1-T5(FDH-409 §4). */
    volatile Set<Long> a1TvingMissing = Set.of();

    /** A2에서 링크 없음으로 줄 회차 — 방을 만든 뒤 시작 회차 링크를 빼 보려고(SD-24 뒤 #10). */
    volatile Set<Long> a2Missing = Set.of();

    /** STOMP 수신 스레드(보고 경로)에서 부른 작품 조회 수 — 회차 사건을 받은 방 도메인의 조회는 빼고 센다. */
    long inboundCalls() {
      return threads.stream().filter(name -> name.startsWith("realtime-inbound-")).count();
    }

    void reset() {
      threads.clear();
      calls.set(0);
      failure = null;
      empty = Set.of();
      a1Prime = false;
      a2ZeroRuntime = false;
      hook = null;
      a1Missing = Set.of();
      a1Absent = Set.of();
      a1TvingMissing = Set.of();
      a2Missing = Set.of();
    }

    @Override
    public Optional<SupportedTitle> findSupportedTitle(long cowatchTitleId) {
      calls.incrementAndGet();
      threads.add(Thread.currentThread().getName());
      Runnable current = hook;
      if (current != null) {
        current.run();
      }
      RuntimeException fail = failure;
      if (fail != null) {
        throw fail;
      }
      if (empty.contains(cowatchTitleId)) {
        return Optional.empty();
      }
      if (cowatchTitleId == 17) {
        Set<Long> missing = new HashSet<>(a1Missing);
        if (a1Prime) {
          missing.add(4138L);
        }
        return Optional.of(a1(missing, a1Absent, a1TvingMissing));
      }
      if (cowatchTitleId == 23) {
        return Optional.of(a2(a2ZeroRuntime, a2Missing));
      }
      return Optional.empty();
    }

    static SupportedTitle a1(Set<Long> missing, Set<Long> absent) {
      return a1(missing, absent, Set.of());
    }

    static SupportedTitle a1(Set<Long> missing, Set<Long> absent, Set<Long> tvingMissing) {
      List<Episode> episodes = new ArrayList<>();
      for (int number = 1; number <= 12; number++) {
        long id = 4126 + number;
        if (!absent.contains(id)) {
          Episode netflix = episode(id, number, !missing.contains(id), 1560);
          List<EpisodeLink> links = new ArrayList<>(netflix.links());
          if (!tvingMissing.contains(id)) {
            links.add(EpisodeLink.of(OttProvider.TVING, tvingVideoId(number), 1446));
          }
          links.add(
              EpisodeLink.of(
                  OttProvider.COUPANG_PLAY, StubFixtures.a1CoupangPlayVideoId(number), 1440));
          episodes.add(
              new Episode(
                  netflix.cowatchEpisodeId(),
                  netflix.episodeId(),
                  netflix.number(),
                  netflix.netflixVideoId(),
                  netflix.netflixUrl(),
                  netflix.urlStatus(),
                  netflix.runtimeSec(),
                  links));
        }
      }
      return new SupportedTitle(
          17, 9L, new AnimeTitle("진격의 거인", null), null, null, List.of(new Season(2, episodes)));
    }

    /** A1 n화의 TVING 영상 코드 — 1화 {@code E003278306}. */
    static String tvingVideoId(int number) {
      return "E%09d".formatted(3_278_305 + number);
    }

    static SupportedTitle a2(boolean zeroRuntime) {
      return a2(zeroRuntime, Set.of());
    }

    static SupportedTitle a2(boolean zeroRuntime, Set<Long> missing) {
      return new SupportedTitle(
          23,
          null,
          new AnimeTitle("예시 작품", null),
          null,
          null,
          List.of(
              new Season(
                  1,
                  List.of(
                      episode(2301, 1, !missing.contains(2301L), 1440),
                      episode(2302, 2, false, 1440),
                      episode(2303, 3, !missing.contains(2303L), zeroRuntime ? 0 : null)))));
    }

    static Episode episode(long id, int number, boolean linked, Integer runtimeSec) {
      String videoId = linked ? "8100" + id : null;
      return new Episode(
          id,
          null,
          number,
          videoId,
          linked ? "https://www.netflix.com/watch/" + videoId : null,
          linked ? "OK" : "MISSING",
          runtimeSec);
    }
  }

  /** 방 접근 — 실제 방 도메인을 부르되 방 찾기·방장 확인·방장 버전을 세고 바꿀 수 있다. */
  static class SpyRoomAccess implements RoomAccess {

    final RoomAccessImpl delegate;
    final AtomicInteger finds = new AtomicInteger();
    final AtomicInteger isHostCalls = new AtomicInteger();
    final AtomicInteger hostVersionCalls = new AtomicInteger();
    final List<String> findOrder = new CopyOnWriteArrayList<>();
    final List<String> isHostThreads = new CopyOnWriteArrayList<>();
    volatile Function<String, Optional<RoomSnapshot>> findOverride;
    volatile Consumer<Optional<RoomSnapshot>> afterFind;
    volatile Runnable afterIsHost;

    /** 「끝난 방」으로 답할 방 — 방장 확인은 false, 방장 버전은 {@code room-ended}(RDS ENDED와 같은 답). */
    final Set<String> ended = ConcurrentHashMap.newKeySet();

    SpyRoomAccess(RoomAccessImpl delegate) {
      this.delegate = delegate;
    }

    void reset() {
      finds.set(0);
      isHostCalls.set(0);
      hostVersionCalls.set(0);
      findOrder.clear();
      isHostThreads.clear();
      findOverride = null;
      afterFind = null;
      afterIsHost = null;
      ended.clear();
    }

    @Override
    public Optional<RoomSnapshot> find(String roomId) {
      finds.incrementAndGet();
      findOrder.add(roomId);
      Function<String, Optional<RoomSnapshot>> override = findOverride;
      Optional<RoomSnapshot> found =
          override != null ? override.apply(roomId) : delegate.find(roomId);
      Consumer<Optional<RoomSnapshot>> hook = afterFind;
      if (hook != null) {
        hook.accept(found);
      }
      return found;
    }

    @Override
    public boolean isMember(String roomId, UUID userId) {
      return delegate.isMember(roomId, userId);
    }

    @Override
    public boolean isHost(String roomId, UUID userId) {
      isHostCalls.incrementAndGet();
      isHostThreads.add(Thread.currentThread().getName());
      boolean host = !ended.contains(roomId) && delegate.isHost(roomId, userId);
      Runnable hook = afterIsHost;
      if (hook != null) {
        hook.run();
      }
      return host;
    }

    @Override
    public long hostVersion(String roomId) {
      hostVersionCalls.incrementAndGet();
      if (ended.contains(roomId)) {
        throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
      }
      return delegate.hostVersion(roomId);
    }

    @Override
    public void requireMember(String roomId, UUID userId) {
      delegate.requireMember(roomId, userId);
    }

    @Override
    public void requireHost(String roomId, UUID userId) {
      delegate.requireHost(roomId, userId);
    }

    @Override
    public void requireHost(String roomId, UUID userId, long expectedHostVersion) {
      delegate.requireHost(roomId, userId, expectedHostVersion);
    }
  }

  /** 브리지 발행 대기열 길이 — 값을 정하고, 게이지를 읽은 스레드를 남긴다. */
  static class QueueGauge {

    final AtomicLong value = new AtomicLong();
    final List<String> readThreads = new CopyOnWriteArrayList<>();

    void reset() {
      value.set(0);
      readThreads.clear();
    }

    double read() {
      readThreads.add(Thread.currentThread().getName());
      return value.get();
    }
  }

  /**
   * 잡은 방송 하나.
   *
   * @param sequence 차례
   * @param roomId 방
   * @param domain 도메인
   * @param type 이벤트 이름
   * @param payload 본문
   */
  record Published(long sequence, String roomId, String domain, String type, Object payload) {}

  /** 방송 — 로컬 버스로 넘기면서 잡아 둔다. */
  static class CapturingBus implements RoomEventBus {

    final RoomEventBus delegate;
    final List<Published> published = new CopyOnWriteArrayList<>();

    CapturingBus(RoomEventBus delegate) {
      this.delegate = delegate;
    }

    @Override
    public void publish(String roomId, String domain, String type, Object payload) {
      published.add(new Published(SEQUENCE.incrementAndGet(), roomId, domain, type, payload));
      delegate.publish(roomId, domain, type, payload);
    }

    /** 그 방의 {@code sync.state} 본문. */
    List<SyncWireState> sync(String roomId) {
      return published.stream()
          .filter(p -> p.roomId().equals(roomId) && p.domain().equals("sync"))
          .map(p -> (SyncWireState) p.payload())
          .toList();
    }

    List<Published> syncPublished(String roomId) {
      return published.stream()
          .filter(p -> p.roomId().equals(roomId) && p.domain().equals("sync"))
          .toList();
    }
  }

  /**
   * 잡은 회차 사건 하나.
   *
   * @param sequence 차례
   * @param event 사건
   * @param thread 받은 스레드
   */
  record Recorded(long sequence, Object event, String thread) {}

  /** 회차 사건 — 발행된 차례대로. */
  static class EventRecorder {

    final List<Recorded> recorded = new CopyOnWriteArrayList<>();

    @EventListener
    void onCompleted(EpisodeCompleted event) {
      record(event);
    }

    @EventListener
    void onChanged(EpisodeChanged event) {
      record(event);
    }

    private void record(Object event) {
      recorded.add(
          new Recorded(SEQUENCE.incrementAndGet(), event, Thread.currentThread().getName()));
    }

    List<Object> events(String roomId) {
      return recorded.stream()
          .map(Recorded::event)
          .filter(
              e ->
                  (e instanceof EpisodeCompleted completed && completed.roomId().equals(roomId))
                      || (e instanceof EpisodeChanged changed && changed.roomId().equals(roomId)))
          .toList();
    }
  }

  /** 조작 스크립트 한 번을 바꾸는 방식. */
  enum Fault {
    /** 실제로 실행한 뒤 시간 초과를 던진다. */
    TIMEOUT_AFTER,
    /** 실행하지 않고 시간 초과를 던진다. */
    TIMEOUT_BEFORE,
    /** 스크립트 오류. */
    SCRIPT_ERROR
  }

  /** 저장소 — 다음 {@code sync-op} 한 번에 장애를 넣거나, 실행 앞에 걸이를 끼운다. */
  static class FlakySyncRepository extends SyncRedisRepository {

    final AtomicReference<Fault> next = new AtomicReference<>();
    final AtomicReference<Consumer<SyncOpArgs>> opHook = new AtomicReference<>();
    final Map<String, AtomicInteger> opCalls = new ConcurrentHashMap<>();
    final AtomicInteger readCalls = new AtomicInteger();
    final List<String> readThreads = new CopyOnWriteArrayList<>();
    final List<String> cleanupThreads = new CopyOnWriteArrayList<>();
    final AtomicReference<Runnable> cleanupHook = new AtomicReference<>();

    FlakySyncRepository(StringRedisTemplate redis) {
      super(redis);
    }

    // 이 빈은 상위 클래스의 @Repository 때문에 예외 변환 프록시로 감싸인다 — 테스트는 칸이 아니라 메서드로만 다룬다.
    void reset() {
      next.set(null);
      opHook.set(null);
      opCalls.clear();
      readCalls.set(0);
      readThreads.clear();
      cleanupThreads.clear();
      cleanupHook.set(null);
    }

    /** 다음 정리 스크립트 한 번 앞에 끼울 일 — 실행기를 막을 때 쓴다. */
    void onNextCleanup(Runnable hook) {
      cleanupHook.set(hook);
    }

    /** 다음 {@code sync-op} 한 번에 장애를 넣는다. */
    void inject(Fault fault) {
      next.set(fault);
    }

    /** {@code sync-op}마다 실행 앞에 부를 일 — 「읽은 뒤 스크립트 전」 경합을 끼울 때 쓴다. null이면 끈다. */
    void beforeOp(Consumer<SyncOpArgs> hook) {
      opHook.set(hook);
    }

    @Override
    public SyncScriptResult op(SyncOpArgs args) {
      opCalls.computeIfAbsent(args.kind(), k -> new AtomicInteger()).incrementAndGet();
      Consumer<SyncOpArgs> hook = opHook.get();
      if (hook != null) {
        hook.accept(args);
      }
      Fault fault = next.getAndSet(null);
      if (fault == null) {
        return super.op(args);
      }
      if (fault == Fault.TIMEOUT_AFTER) {
        super.op(args);
        throw new QueryTimeoutException("injected timeout after execution");
      }
      if (fault == Fault.TIMEOUT_BEFORE) {
        throw new QueryTimeoutException("injected timeout before execution");
      }
      throw new RedisSystemException("injected script error", null);
    }

    @Override
    public SyncReadResult read(String roomId) {
      readCalls.incrementAndGet();
      readThreads.add(Thread.currentThread().getName());
      return super.read(roomId);
    }

    @Override
    public boolean cleanup(String roomId) {
      cleanupThreads.add(Thread.currentThread().getName());
      Runnable hook = cleanupHook.getAndSet(null);
      if (hook != null) {
        hook.run();
      }
      return super.cleanup(roomId);
    }

    /** 정리 스크립트를 부른 스레드. */
    List<String> cleanupThreads() {
      return List.copyOf(cleanupThreads);
    }

    int opCalls(String kind) {
      AtomicInteger count = opCalls.get(kind);
      return count == null ? 0 : count.get();
    }

    /** 읽기 스크립트 호출 수. */
    int readCalls() {
      return readCalls.get();
    }

    /** STOMP 수신 스레드(보고 경로)에서 부른 읽기 스크립트 수 — 회차 사건을 받은 방 도메인의 상태 조회는 빼고 센다. */
    long inboundReads() {
      return readThreads.stream().filter(name -> name.startsWith("realtime-inbound-")).count();
    }
  }
}
