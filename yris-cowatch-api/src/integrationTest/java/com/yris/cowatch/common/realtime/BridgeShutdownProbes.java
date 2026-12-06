package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.rabbit.BridgeConnectionState;
import com.yris.cowatch.common.event.rabbit.BridgeLifecycle;
import com.yris.cowatch.presence.service.PresenceLifecycle;
import com.yris.cowatch.presence.service.RoomCloseExecutor;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.time.Duration;
import java.util.Map;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * 브리지 정지 단계 바로 앞·뒤, 접속 상태 정지 뒤, 빈 소멸 중에 본 것 — 소비 컨테이너가 돌고 있었는지, 정지 뒤·소멸 중에도 종료 명령과 방 이벤트를 낼 수 있는지,
 * 접속 상태가 그 뒤에 멈추는지. 앱 소스로만 넘긴다(애노테이션이 없어 앱이 훑어 가지 않는다).
 *
 * <p>정지 뒤에 낼 것(종료 봉투·이벤트 수)은 테스트가 넣어 둔다.
 */
class BridgeShutdownProbes {

  static volatile boolean runningBeforeBridge;
  static volatile boolean runningAfterBridge;
  static volatile String endRoom;
  static volatile RoomEndedEnvelope endEnvelope;
  static volatile RuntimeException endFailure;
  static volatile String lateRoom;
  static volatile int lateEvents;

  /** 브리지 정지 뒤에 방 수명으로 끝낼 방 — 종료 사건 리스너가 종료 명령을 낸다. */
  static volatile String lifecycleEndRoom;

  static volatile RuntimeException lifecycleEndFailure;
  static volatile boolean presenceRunningAfterBridge;
  static volatile boolean presenceRunningAfterPresence;

  /** 빈 소멸 중에 종료 명령을 낼 방·봉투와 낼 방 이벤트 수(방은 {@link #lateRoom}). */
  static volatile String destroyEndRoom;

  static volatile RoomEndedEnvelope destroyEndEnvelope;
  static volatile RuntimeException destroyEndFailure;
  static volatile int destroyEvents;
  static volatile BridgeConnectionState.Publish publishAtDestroy;

  static void reset() {
    runningBeforeBridge = false;
    runningAfterBridge = true;
    endRoom = null;
    endEnvelope = null;
    endFailure = null;
    lateRoom = null;
    lateEvents = 0;
    lifecycleEndRoom = null;
    lifecycleEndFailure = null;
    presenceRunningAfterBridge = false;
    presenceRunningAfterPresence = true;
    destroyEndRoom = null;
    destroyEndEnvelope = null;
    destroyEndFailure = null;
    destroyEvents = 0;
    publishAtDestroy = null;
  }

  private static boolean anyContainerRunning(ApplicationContext context) {
    return context.getBeansOfType(SimpleMessageListenerContainer.class).values().stream()
        .anyMatch(SimpleMessageListenerContainer::isRunning);
  }

  private static boolean allContainersRunning(ApplicationContext context) {
    return context.getBeansOfType(SimpleMessageListenerContainer.class).values().stream()
        .allMatch(SimpleMessageListenerContainer::isRunning);
  }

  /** 연결 나눠 닫기가 끝난 뒤, 브리지가 멈추기 직전. */
  @Bean
  ShutdownProbes.Phase beforeBridgePhase(ApplicationContext context) {
    return new ShutdownProbes.Phase(
        "before-bridge",
        BridgeLifecycle.PHASE + 1,
        0,
        () -> runningBeforeBridge = allContainersRunning(context));
  }

  /** 브리지가 멈춘 직후 — 종료 명령과 방 이벤트를 낸다. */
  @Bean
  ShutdownProbes.Phase afterBridgePhase(ApplicationContext context) {
    return new ShutdownProbes.Phase(
        "after-bridge",
        BridgeLifecycle.PHASE - 1,
        0,
        () -> {
          runningAfterBridge = anyContainerRunning(context);
          presenceRunningAfterBridge = context.getBean(PresenceLifecycle.class).isRunning();
          if (endRoom != null) {
            try {
              context.getBean(ControlPublisher.class).publishEnd(endRoom, endEnvelope);
            } catch (RuntimeException e) {
              endFailure = e;
            }
          }
          RoomEventBus bus = context.getBean(RoomEventBus.class);
          for (int i = 1; i <= lateEvents; i++) {
            bus.publish(lateRoom, "chat", "chat.message", Map.of("i", "late-" + i));
          }
          if (lifecycleEndRoom != null) {
            try {
              context.getBean(RoomLifecycle.class).end(lifecycleEndRoom, "EMPTY_TIMEOUT");
              context.getBean(RoomCloseExecutor.class).awaitIdle(Duration.ofSeconds(3));
            } catch (RuntimeException e) {
              lifecycleEndFailure = e;
            }
          }
        });
  }

  /** 접속 상태 정지 단계 바로 뒤 — 접속 상태가 멈췄는지 적는다. */
  @Bean
  ShutdownProbes.Phase afterPresencePhase(ApplicationContext context) {
    return new ShutdownProbes.Phase(
        "after-presence",
        PresenceLifecycle.PHASE - 1,
        0,
        () -> presenceRunningAfterPresence = context.getBean(PresenceLifecycle.class).isRunning());
  }

  /**
   * 빈 소멸 중 — 버스·제어 발행 빈에 기대므로 그 둘보다 먼저 소멸한다. 발행 연결 상태를 적고 종료 명령과 방 이벤트를 낸다(이벤트는 버스가 소멸하며 대기열을 비울 때
   * 나간다).
   */
  @Bean
  DisposableBean destroyingPublisher(
      RoomEventBus bus, ControlPublisher control, BridgeConnectionState state) {
    return () -> {
      publishAtDestroy = state.publish();
      if (destroyEndRoom != null) {
        try {
          control.publishEnd(destroyEndRoom, destroyEndEnvelope);
        } catch (RuntimeException e) {
          destroyEndFailure = e;
        }
      }
      for (int i = 1; i <= destroyEvents; i++) {
        bus.publish(lateRoom, "chat", "chat.message", Map.of("i", "destroy-" + i));
      }
    };
  }
}
