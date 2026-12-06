package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.profile.GuestRoomNaming;
import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.room.service.LobbyViewerCount;
import java.time.Clock;
import org.springframework.context.ApplicationContext;

/**
 * 한 JVM 안의 둘째 서버 — instanceId가 다른 로컬 세션 표와 접속 상태 묶음(훅·발행·재구축·스윕·생존 갱신). 저장소·방 도메인·처리기·방 이벤트는 컨텍스트의
 * 것을 함께 쓴다(같은 Redis). 발행·재구축 실행기는 만들 때 켜고 닫을 때 끈다.
 */
public final class PresenceBundle implements AutoCloseable {

  public final LocalSessionRegistry registry;
  public final PresenceRedisRepository repository;
  public final PresenceService service;
  public final ViewerCountPublisher publisher;
  public final PresenceRebuilder rebuilder;
  public final TimerSweeper sweeper;
  public final InstanceHeartbeat heartbeat;

  private PresenceBundle(
      LocalSessionRegistry registry,
      PresenceRedisRepository repository,
      PresenceService service,
      ViewerCountPublisher publisher,
      PresenceRebuilder rebuilder,
      TimerSweeper sweeper,
      InstanceHeartbeat heartbeat) {
    this.registry = registry;
    this.repository = repository;
    this.service = service;
    this.publisher = publisher;
    this.rebuilder = rebuilder;
    this.sweeper = sweeper;
    this.heartbeat = heartbeat;
  }

  /**
   * @param repository 이 서버가 쓸 저장소 — 호출을 세려면 스파이를 넘긴다
   */
  public static PresenceBundle create(
      ApplicationContext context,
      PresenceProperties properties,
      PresenceRedisRepository repository) {
    return create(
        context,
        properties,
        repository,
        context.getBean(HostDelegationHandler.class),
        context.getBean(EmptyRoomHandler.class));
  }

  /**
   * @param delegation 이 서버의 스윕이 부를 위임 처리기
   * @param emptyRooms 이 서버의 스윕이 부를 빈 방 처리기
   */
  public static PresenceBundle create(
      ApplicationContext context,
      PresenceProperties properties,
      PresenceRedisRepository repository,
      HostDelegationHandler delegation,
      EmptyRoomHandler emptyRooms) {
    return create(
        context, properties, repository, delegation, emptyRooms, context.getBean(Clock.class));
  }

  /**
   * @param clock 이 서버의 시계 — 스케줄을 실제로 돌려 보는 테스트는 실제 시계를 넘긴다
   */
  public static PresenceBundle create(
      ApplicationContext context,
      PresenceProperties properties,
      PresenceRedisRepository repository,
      HostDelegationHandler delegation,
      EmptyRoomHandler emptyRooms,
      Clock clock) {
    LocalSessionRegistry registry = new LocalSessionRegistry();
    PresenceMetrics metrics = context.getBean(PresenceMetrics.class);
    ViewerCountPublisher publisher =
        new ViewerCountPublisher(
            repository,
            registry,
            context.getBean(RoomEventBus.class),
            context.getBean(LobbyViewerCount.class),
            context.getBean(DisplayNameResolver.class),
            metrics,
            properties,
            clock);
    PresenceService service =
        new PresenceService(
            repository,
            registry,
            publisher,
            metrics,
            properties,
            clock,
            context.getBean(UsageEventRecorder.class),
            context.getBean(GuestRoomNaming.class));
    PresenceRebuilder rebuilder =
        new PresenceRebuilder(
            service,
            repository,
            registry,
            context.getBean(RoomAccess.class),
            publisher,
            metrics,
            clock);
    TimerSweeper sweeper =
        new TimerSweeper(
            repository,
            service,
            publisher,
            rebuilder,
            delegation,
            emptyRooms,
            registry,
            metrics,
            properties,
            clock);
    InstanceHeartbeat heartbeat =
        new InstanceHeartbeat(repository, registry, rebuilder, properties, clock);
    publisher.start();
    rebuilder.start();
    return new PresenceBundle(
        registry, repository, service, publisher, rebuilder, sweeper, heartbeat);
  }

  /** 재시도 목록 상한만 바꾼 설정. */
  public static PresenceProperties withRetryMaxPairs(PresenceProperties base, int maxPairs) {
    return new PresenceProperties(
        base.gracePeriod(),
        base.emptyPeriod(),
        base.sweep(),
        base.retryDelay(),
        base.timerLockTtl(),
        base.heartbeat(),
        base.reserveDelay(),
        base.publish(),
        new PresenceProperties.Retry(maxPairs, base.retry().batch()),
        base.deadInstance(),
        base.scheduling(),
        base.handover(),
        base.hostBroadcast());
  }

  /** 발행 실행기 스레드 수·대기열 용량만 바꾼 설정. */
  public static PresenceProperties withPublish(PresenceProperties base, int threads, int queue) {
    return new PresenceProperties(
        base.gracePeriod(),
        base.emptyPeriod(),
        base.sweep(),
        base.retryDelay(),
        base.timerLockTtl(),
        base.heartbeat(),
        base.reserveDelay(),
        new PresenceProperties.Publish(threads, queue),
        base.retry(),
        base.deadInstance(),
        base.scheduling(),
        base.handover(),
        base.hostBroadcast());
  }

  public String instanceId() {
    return registry.instanceId();
  }

  @Override
  public void close() {
    publisher.stop();
    rebuilder.stop();
  }
}
