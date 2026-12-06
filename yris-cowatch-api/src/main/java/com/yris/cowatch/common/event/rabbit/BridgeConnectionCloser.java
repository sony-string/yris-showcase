package com.yris.cowatch.common.event.rabbit;

import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 종료 때 브리지 연결을 닫기 한도 안에 끊는다.
 *
 * <p>연결 팩토리는 연결을 닫기 전에 캐시한 채널을 하나씩 닫고, 채널마다 브로커의 닫기 응답을 채널 응답 한도(10초)까지 기다린다. 느리거나 응답 없는 브로커에서는 소비
 * 연결 닫기(수명 정지 맨 끝)와 발행 연결 닫기(빈 소멸)가 각각 약 10초를 더해 종료 대기를 넘길 수 있다. 연결을 먼저 끊으면 채널은 이미 닫혀 곧바로 지나간다.
 *
 * <ul>
 *   <li>소비 연결: 앱의 다른 수명 정지(레디스 연결 정지 포함) 뒤, 로깅 정리·연결 팩토리의 수명 정지 앞 단계에서 끊는다
 *   <li>발행 연결: 버스·제어 발행 빈이 대기열과 확인을 비운 뒤(그 둘이 이 빈에 기대어 먼저 소멸한다), 연결 팩토리 소멸 앞에서 끊는다(이 빈이 연결 팩토리에
 *       기댄다)
 * </ul>
 *
 * <p>끊을 때 브로커의 닫기 응답은 {@link BridgeConfig#CLOSE_TIMEOUT_MILLIS}까지만 기다린다.
 */
@Component
@Profile("!stub")
public class BridgeConnectionCloser implements SmartLifecycle, DisposableBean {

  /**
   * 연결 팩토리의 수명 정지({@link Integer#MIN_VALUE})와 스프링 Boot 로깅 정리({@code Integer.MIN_VALUE + 1})보다 앞 —
   * 끊을 때 남는 로그가 로깅 정리 뒤로 밀리지 않게 한다. 레디스 연결(단계 0)과 채널 실행기(단계 0)는 이미 멈춘 뒤다.
   */
  static final int PHASE = Integer.MIN_VALUE + 2;

  private final BridgeConnectionState state;
  private final RoomBindingChannel bindings;
  private volatile boolean running;

  /**
   * @param connectionFactory 쓰지 않는다 — 이 빈이 연결 팩토리보다 먼저 소멸하게 기댄다
   */
  public BridgeConnectionCloser(
      ConnectionFactory connectionFactory,
      BridgeConnectionState state,
      RoomBindingChannel bindings) {
    this.state = state;
    this.bindings = bindings;
  }

  /** 방 바인딩 호출을 다시 받는다 — 멈췄다가 다시 시작되면 멈출 때 닫은 호출 실행기를 다시 연다. */
  @Override
  public void start() {
    bindings.startCalls();
    running = true;
  }

  /** 방 바인딩 호출을 막고 소비 연결을 끊는다 — 막지 않으면 끊긴 연결로 바인딩 호출이 새 연결을 연다. */
  @Override
  public void stop() {
    running = false;
    bindings.stopCalls();
    abort(state.consumeConnection());
  }

  /** 발행 연결을 끊는다. */
  @Override
  public void destroy() {
    abort(state.publishConnection());
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return PHASE;
  }

  private static void abort(Object connection) {
    if (connection instanceof com.rabbitmq.client.Connection client && client.isOpen()) {
      client.abort(BridgeConfig.CLOSE_TIMEOUT_MILLIS);
    }
  }
}
