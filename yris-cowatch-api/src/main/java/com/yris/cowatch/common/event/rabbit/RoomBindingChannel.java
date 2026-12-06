package com.yris.cowatch.common.event.rabbit;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.ChannelContinuationTimeoutException;
import com.rabbitmq.client.ShutdownSignalException;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpTimeoutException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.connection.ChannelProxy;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 방 바인딩의 브로커 호출 — 한 방의 바인딩 둘(실시간 큐·제어 큐)을 만들고 푼다.
 *
 * <p>소비 연결에서 한다. 이 서버의 큐는 선언한 연결만 쓸 수 있고(배타), 브로커가 발행 연결을 막아도 이 연결은 막히지 않는다.
 *
 * <p>둘을 채널 하나에서 차례로 부른다. 둘은 원자가 아니어서 한쪽만 될 수 있는데, 그런 방은 호출한 쪽이 미확인으로 두고 다시 묶는다(묶기·풀기 모두 멱등이다).
 *
 * <p>브로커 호출은 전용 스레드({@code bridge-bind})가 하고, 부른 쪽은 그 결과를 호출 상한까지만 기다린다. 묶기는 1초 안에 돌아와야 하는데, 연결의 응답
 * 대기를 그만큼 줄이면 느린 브로커에서 소비자 시작·선언 같은 다른 호출까지 중간에 포기하게 되고, 포기한 「채널 열기」는 브로커에만 늦게 열린 채 남아 쌓인다. 그래서 연결의
 * 응답 대기는 길게 두고 마감은 부른 쪽 대기로 건다. 상한을 넘긴 호출은 버려지지 않고 끝까지 가서 채널을 온전히 돌려준다 — 늦게 성공해도 부른 쪽은 이미 미확인으로
 * 돌아갔고, 다음 재시도가 다시 묶어 확인한다.
 *
 * <p>스레드 수가 이 경로가 동시에 쥐는 채널 수다. 늦은 호출이 쌓여도 연결당 채널 상한(8) 안에서 멈추게, 소비자 셋과 선언 몫을 뺀 넷으로 둔다. 기다리는 호출이
 * 대기열 상한을 넘으면 곧바로 실패한다.
 */
@Component
@Profile("!stub")
public class RoomBindingChannel implements DisposableBean {

  /** 부른 쪽이 기다리는 상한 — 채널 대기 100ms와 바인드 둘(각 400ms)의 몫이다. */
  public static final Duration CALL_TIMEOUT = Duration.ofMillis(900);

  private static final int THREADS = 4;
  private static final int QUEUE_CAPACITY = 64;
  private static final int NOT_FOUND = 404;

  private final RabbitTemplate template;
  private final BridgeTopology topology;
  private final AmqpAdmin admin;
  private final long callTimeoutNanos;
  private final int threads;
  private final int queueCapacity;
  private final AtomicInteger sequence = new AtomicInteger();
  private volatile ThreadPoolExecutor executor;

  @Autowired
  public RoomBindingChannel(
      ConnectionFactory connectionFactory, BridgeTopology topology, AmqpAdmin admin) {
    this(connectionFactory, topology, admin, CALL_TIMEOUT, THREADS, QUEUE_CAPACITY);
  }

  RoomBindingChannel(
      ConnectionFactory connectionFactory,
      BridgeTopology topology,
      AmqpAdmin admin,
      Duration callTimeout,
      int threads,
      int queueCapacity) {
    this.template = new RabbitTemplate(connectionFactory);
    this.topology = topology;
    this.admin = admin;
    this.callTimeoutNanos = callTimeout.toNanos();
    this.threads = threads;
    this.queueCapacity = queueCapacity;
    this.executor = newExecutor();
  }

  private ThreadPoolExecutor newExecutor() {
    return new ThreadPoolExecutor(
        threads,
        threads,
        0,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(queueCapacity),
        runnable ->
            Thread.ofPlatform()
                .name("bridge-bind-" + sequence.incrementAndGet())
                .daemon()
                .unstarted(runnable));
  }

  /**
   * 그 방의 바인딩 둘을 만든다 — 브로커가 둘 다 확인하면 돌아온다. 티어표 ID({@code t_})면 실시간 큐에 {@code tier.{boardId}} 하나만
   * 묶는다.
   *
   * @throws RuntimeException 호출 상한 안에 확인되지 않았거나(응답·채널 대기 초과, 대기열 넘침) 거부됐으면
   */
  public void bind(String roomId) {
    if (BridgeTopology.isTierBoard(roomId)) {
      call(
          channel ->
              channel.queueBind(
                  topology.realtimeQueue(),
                  BridgeTopology.ROOMS_EXCHANGE,
                  BridgeTopology.tierKey(roomId)));
      return;
    }
    call(
        channel -> {
          channel.queueBind(
              topology.realtimeQueue(),
              BridgeTopology.ROOMS_EXCHANGE,
              BridgeTopology.realtimeKey(roomId));
          channel.queueBind(
              topology.controlQueue(),
              BridgeTopology.ROOMS_EXCHANGE,
              BridgeTopology.controlKey(roomId));
        });
  }

  /**
   * 그 방의 바인딩 둘을 푼다(티어표면 하나). 없는 바인딩을 풀어도 성공이다.
   *
   * @throws RuntimeException 호출 상한 안에 확인되지 않았거나 거부됐으면
   */
  public void unbind(String roomId) {
    if (BridgeTopology.isTierBoard(roomId)) {
      call(
          channel ->
              channel.queueUnbind(
                  topology.realtimeQueue(),
                  BridgeTopology.ROOMS_EXCHANGE,
                  BridgeTopology.tierKey(roomId)));
      return;
    }
    call(
        channel -> {
          channel.queueUnbind(
              topology.realtimeQueue(),
              BridgeTopology.ROOMS_EXCHANGE,
              BridgeTopology.realtimeKey(roomId));
          channel.queueUnbind(
              topology.controlQueue(),
              BridgeTopology.ROOMS_EXCHANGE,
              BridgeTopology.controlKey(roomId));
        });
  }

  /** 익스체인지·큐·폐기 바인딩을 다시 선언한다(멱등). */
  public void redeclare() {
    admin.initialize();
  }

  /**
   * 새 호출을 받지 않고, 기다리는 호출은 거둬 그 호출자가 곧바로 실패하게 하며, 진행 중 호출은 끊는다 — 종료 때 소비 연결을 끊기 전에 부른다. 끊긴 연결로 템플릿이
   * 채널을 얻으면 연결 팩토리가 새 연결을 연다(연결 팩토리 잠금을 쥔 채 핸드셰이크). 그 뒤 부른 쪽은 곧바로 실패한다.
   */
  synchronized void stopCalls() {
    for (Runnable queued : executor.shutdownNow()) {
      if (queued instanceof Future<?> waiting) {
        waiting.cancel(false);
      }
    }
  }

  /** 멈춘 호출을 다시 받는다 — 수명이 멈춘 뒤 다시 시작될 때 부른다. 멈추지 않았으면 그대로 둔다. */
  synchronized void startCalls() {
    if (executor.isShutdown()) {
      executor = newExecutor();
    }
  }

  @Override
  public void destroy() {
    stopCalls();
  }

  /**
   * @return 브로커가 「그런 큐·익스체인지가 없다」로 거부한 실패인지 — 다시 묶기 전에 자원을 다시 선언해야 한다
   */
  static boolean isNotFound(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof ShutdownSignalException signal
          && signal.getReason() instanceof AMQP.Channel.Close close
          && close.getReplyCode() == NOT_FOUND) {
        return true;
      }
      if (cause.getCause() == cause) {
        break;
      }
    }
    return false;
  }

  /** 전용 스레드에 맡기고 호출 상한까지만 기다린다. 아직 시작하지 않은 호출은 거두고, 시작한 호출은 끝까지 가게 둔다. */
  private void call(BrokerCalls calls) {
    ThreadPoolExecutor current = executor;
    Future<?> done;
    try {
      done = current.submit(() -> onChannel(calls));
    } catch (RejectedExecutionException e) {
      throw current.isShutdown() ? stopped() : new AmqpTimeoutException("방 바인딩 호출이 밀려 있다");
    }
    try {
      done.get(callTimeoutNanos, TimeUnit.NANOSECONDS);
    } catch (CancellationException e) {
      throw stopped();
    } catch (TimeoutException e) {
      done.cancel(false);
      throw new AmqpTimeoutException("방 바인딩이 호출 상한 안에 확인되지 않았다");
    } catch (ExecutionException e) {
      if (e.getCause() instanceof RuntimeException failure) {
        throw failure;
      }
      throw new AmqpException("방 바인딩 호출 실패", e.getCause());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      done.cancel(false);
      throw new AmqpTimeoutException("방 바인딩을 기다리다 중단됐다");
    }
  }

  private static AmqpException stopped() {
    return new AmqpException("방 바인딩 호출을 멈췄다 — 브리지가 멈추는 중이다");
  }

  /** 채널 하나에서 브로커 호출을 차례로 한다. 실패한 채널은 닫는다 — 응답을 받지 못한 요청이 남은 채널을 다시 쓰면 늦은 응답이 다음 호출의 응답으로 읽힌다. */
  private void onChannel(BrokerCalls calls) {
    try {
      template.execute(
          channel -> {
            // 원 채널에 부른다 — 캐시 채널 프록시는 원 채널이 닫혔으면 새 채널을 만들고, 연결도 닫혔으면 새 연결을 연다. 종료 중 소비 연결을 끊은 뒤
            // 진행 중이던 호출이 그 길로 새 연결을 열지 않게, 닫힌 채널은 그대로 실패하게 둔다.
            Channel target =
                channel instanceof ChannelProxy proxy ? proxy.getTargetChannel() : channel;
            try {
              calls.on(target);
              return null;
            } catch (IOException | RuntimeException e) {
              abort(target);
              throw e;
            }
          });
    } catch (RuntimeException e) {
      abortUnopened(e);
      throw e;
    }
  }

  /**
   * 채널을 여는 요청이 연결의 응답 대기를 넘겼으면, 열다 만 그 채널을 닫는다. 클라이언트는 포기했지만 브로커는 늦게라도 그 채널을 열고, 닫는 쪽이 없으면 연결이 끊길
   * 때까지 연결당 채널 상한 밖에 남는다.
   */
  private static void abortUnopened(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof ChannelContinuationTimeoutException timeout
          && timeout.getMethod() instanceof AMQP.Channel.Open
          && timeout.getChannel() instanceof Channel unopened) {
        abort(unopened);
        return;
      }
      if (cause.getCause() == cause) {
        return;
      }
    }
  }

  private static void abort(Channel channel) {
    try {
      channel.abort();
    } catch (IOException | RuntimeException ignored) {
      // 이미 닫힌 채널이다.
    }
  }

  /** 채널 하나에서 할 브로커 호출. */
  @FunctionalInterface
  private interface BrokerCalls {
    void on(Channel channel) throws IOException;
  }
}
