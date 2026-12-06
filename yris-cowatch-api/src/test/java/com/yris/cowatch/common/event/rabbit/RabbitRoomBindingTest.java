package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ShutdownSignalException;
import com.yris.cowatch.common.realtime.BindStatus;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

/**
 * 방 바인딩의 참조 수·확인 여부·방 잠금 — 브로커 호출만 가짜로 두고 나머지는 실제 코드다.
 *
 * <p>가짜 채널은 브로커의 바인딩 집합을 흉내 낸다(묶으면 넣고 풀면 뺀다). 경쟁 케이스는 래치로 두 호출을 실제로 겹치게 한다.
 */
class RabbitRoomBindingTest {

  private static final String R1 = "r_00000000000070008000000000000101";
  private static final String R2 = "r_00000000000070008000000000000102";

  /** 브로커 흉내 — 호출을 세고, 방마다 한 번 쓸 동작(지연·실패)을 걸 수 있다. */
  static class FakeChannel extends RoomBindingChannel {

    final Set<String> bound = ConcurrentHashMap.newKeySet();
    final List<String> calls = new CopyOnWriteArrayList<>();
    final Map<String, Consumer<String>> onBind = new ConcurrentHashMap<>();
    final Map<String, Consumer<String>> onUnbind = new ConcurrentHashMap<>();
    final AtomicInteger redeclares = new AtomicInteger();

    FakeChannel() {
      super(
          mock(ConnectionFactory.class),
          new BridgeTopology("cw-test00000000"),
          mock(AmqpAdmin.class));
    }

    @Override
    public void bind(String roomId) {
      calls.add("bind " + roomId);
      Consumer<String> hook = onBind.get(roomId);
      if (hook != null) {
        hook.accept(roomId);
      }
      bound.add(roomId);
    }

    @Override
    public void unbind(String roomId) {
      calls.add("unbind " + roomId);
      Consumer<String> hook = onUnbind.get(roomId);
      if (hook != null) {
        hook.accept(roomId);
      }
      bound.remove(roomId);
    }

    @Override
    public void redeclare() {
      calls.add("redeclare");
      redeclares.incrementAndGet();
    }

    long binds(String roomId) {
      return calls.stream().filter(("bind " + roomId)::equals).count();
    }

    long unbinds(String roomId) {
      return calls.stream().filter(("unbind " + roomId)::equals).count();
    }
  }

  private final MeterRegistry meters = new SimpleMeterRegistry();
  private final BridgeMetrics metrics = new BridgeMetrics(meters);
  private final BridgeConnectionState state = new BridgeConnectionState(metrics);
  private final FakeChannel channel = new FakeChannel();
  private final RabbitRoomBinding binding = new RabbitRoomBinding(state, channel, metrics);
  private final ExecutorService threads = Executors.newCachedThreadPool();

  @AfterEach
  void stopThreads() {
    threads.shutdownNow();
  }

  private void connect() {
    state.consumeOpened(new Object());
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new AssertionError("latch not released");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }

  private double bindingsGauge() {
    return meters.get("yris.bridge.bindings").gauge().value();
  }

  @Nested
  @DisplayName("참조 수")
  class References {

    @Test
    @DisplayName("같은 방을 두 번 묶으면 브로커 바인드는 처음 한 번뿐이고, 첫 풀기는 브로커를 건드리지 않으며, 둘째 풀기가 풀고 방 상태를 지운다")
    void bindsOnFirstAndUnbindsOnLast() {
      connect();

      assertThat(binding.acquire(R1)).isEqualTo(BindStatus.CONFIRMED);
      assertThat(binding.acquire(R1)).isEqualTo(BindStatus.CONFIRMED);
      assertThat(channel.binds(R1)).isEqualTo(1);
      assertThat(bindingsGauge()).isEqualTo(1);

      binding.release(R1);
      assertThat(channel.unbinds(R1)).isZero();
      assertThat(binding.references(R1)).isEqualTo(1);

      binding.release(R1);
      assertThat(channel.unbinds(R1)).isEqualTo(1);
      assertThat(binding.tracked(R1)).isFalse();
      assertThat(channel.bound).isEmpty();
      assertThat(bindingsGauge()).isZero();
    }

    @Test
    @DisplayName("묶고 풀고 다시 묶으면(구독 되돌리기 뒤 재시도) 참조 1에 바인딩이 있다")
    void rebindsAfterRelease() {
      connect();

      binding.acquire(R1);
      binding.release(R1);
      assertThat(binding.acquire(R1)).isEqualTo(BindStatus.CONFIRMED);

      assertThat(binding.references(R1)).isEqualTo(1);
      assertThat(channel.bound).containsExactly(R1);
    }

    @Test
    @DisplayName("참조가 없는 방을 풀면 아무것도 하지 않고 WARN만 남긴다")
    void ignoresUnpairedRelease() {
      connect();

      try (CapturedLogs logs = CapturedLogs.of(RabbitRoomBinding.class)) {
        binding.release(R1);

        assertThat(logs.warnings()).containsExactly("bridge.bind.unpaired-release");
      }
      assertThat(channel.calls).isEmpty();
      assertThat(binding.references(R1)).isZero();
    }
  }

  @Nested
  @DisplayName("방 단위 직렬화")
  class Serialization {

    @Test
    @DisplayName("같은 방에서 마지막 풀기와 새 묶기를 100번 겹쳐도 참조 1에 바인딩이 남고, 묶기는 매번 확인으로 돌아온다")
    void survivesCrossedReleaseAndAcquire() throws Exception {
      connect();
      binding.acquire(R1);
      // 브로커 호출에 짧은 틈을 넣어 풀기와 묶기가 실제로 겹치게 한다.
      channel.onBind.put(R1, room -> Thread.onSpinWait());
      channel.onUnbind.put(R1, room -> Thread.yield());

      for (int i = 0; i < 100; i++) {
        CyclicBarrier together = new CyclicBarrier(2);
        Future<?> release =
            threads.submit(
                () -> {
                  together.await();
                  binding.release(R1);
                  return null;
                });
        Future<BindStatus> acquire =
            threads.submit(
                () -> {
                  together.await();
                  return binding.acquire(R1);
                });
        release.get(5, TimeUnit.SECONDS);

        assertThat(acquire.get(5, TimeUnit.SECONDS)).as("회차 %d", i).isEqualTo(BindStatus.CONFIRMED);
        assertThat(binding.references(R1)).as("회차 %d 참조", i).isEqualTo(1);
        assertThat(channel.bound).as("회차 %d 바인딩", i).containsExactly(R1);
      }
      assertThat(binding.confirmed(R1)).isTrue();
    }

    @Test
    @DisplayName("풀리는 중인 방을 새로 묶으면 풀기가 끝나기를 기다렸다가 다시 묶는다 — 곧 풀릴 바인딩을 확인된 것으로 읽지 않는다")
    void waitsForUnbindInProgress() throws Exception {
      connect();
      binding.acquire(R1);
      CountDownLatch unbinding = new CountDownLatch(1);
      CountDownLatch letUnbindFinish = new CountDownLatch(1);
      channel.onUnbind.put(
          R1,
          room -> {
            unbinding.countDown();
            await(letUnbindFinish);
          });

      Future<?> release = threads.submit(() -> binding.release(R1));
      await(unbinding);
      Future<BindStatus> acquire = threads.submit(() -> binding.acquire(R1));
      Thread.sleep(150);

      assertThat(acquire.isDone()).isFalse();
      letUnbindFinish.countDown();
      release.get(5, TimeUnit.SECONDS);
      // 잠금을 기다린 시간만큼 브로커 호출에 쓸 시간이 줄어, 이 묶기는 확인일 수도 미확인일 수도 있다. 미확인이면 재시도가 묶는다.
      if (acquire.get(5, TimeUnit.SECONDS) == BindStatus.UNCONFIRMED) {
        assertThat(binding.confirmed(R1)).isFalse();
        assertThat(binding.retryUnconfirmed()).isEqualTo(1);
      }
      assertThat(binding.confirmed(R1)).isTrue();
      assertThat(channel.calls).containsExactly("bind " + R1, "unbind " + R1, "bind " + R1);
      assertThat(channel.bound).containsExactly(R1);
      assertThat(binding.references(R1)).isEqualTo(1);
    }

    @Test
    @DisplayName("한 방의 바인드가 800ms 붙잡혀 있어도 다른 방 묶기는 100ms 안에 돌아온다")
    void doesNotWaitForOtherRooms() throws Exception {
      connect();
      CountDownLatch binding1 = new CountDownLatch(1);
      channel.onBind.put(
          R1,
          room -> {
            binding1.countDown();
            try {
              Thread.sleep(800);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          });

      Future<BindStatus> slow = threads.submit(() -> binding.acquire(R1));
      await(binding1);
      long started = System.nanoTime();
      BindStatus other = binding.acquire(R2);
      long took = millisSince(started);

      assertThat(other).isEqualTo(BindStatus.CONFIRMED);
      assertThat(took).isLessThanOrEqualTo(100);
      assertThat(slow.get(5, TimeUnit.SECONDS)).isEqualTo(BindStatus.CONFIRMED);
    }

    @Test
    @DisplayName(
        "다시 묶기가 방 잠금을 1.5초 쥔 동안 다른 연결이 같은 방을 묶으면 1.05초 안에 미확인으로 돌아오고 참조는 2다 — 그 뒤 재시도가 확인하고, 풀기는 둘째에만 브로커를 건드린다")
    void returnsUnconfirmedWhenRoomLockIsHeld() throws Exception {
      connect();
      binding.acquire(R1);
      // 새 연결: 방은 미확인이 되고 다시 묶기가 시작된다.
      state.consumeOpened(new Object());
      CountDownLatch rebinding = new CountDownLatch(1);
      CountDownLatch letRebindFinish = new CountDownLatch(1);
      channel.onBind.put(
          R1,
          room -> {
            rebinding.countDown();
            await(letRebindFinish);
          });
      Future<Integer> rebind = threads.submit(binding::rebindAll);
      await(rebinding);

      long started = System.nanoTime();
      BindStatus status = binding.acquire(R1);
      long took = millisSince(started);

      assertThat(status).isEqualTo(BindStatus.UNCONFIRMED);
      assertThat(took).isBetween(900L, 1050L);
      assertThat(binding.references(R1)).isEqualTo(2);

      channel.onBind.remove(R1);
      letRebindFinish.countDown();
      assertThat(rebind.get(5, TimeUnit.SECONDS)).isEqualTo(1);
      assertThat(binding.confirmed(R1)).isTrue();
      assertThat(channel.bound).containsExactly(R1);

      binding.release(R1);
      assertThat(channel.unbinds(R1)).isZero();
      binding.release(R1);
      assertThat(channel.unbinds(R1)).isEqualTo(1);
      assertThat(binding.tracked(R1)).isFalse();
    }

    @Test
    @DisplayName("방 잠금을 기다리다 남은 시간이 브로커 호출 상한(900ms)보다 짧아지면 묶지 않고 미확인으로 돌아오고, 재시도가 묶는다")
    void skipsBindWhenBudgetIsGone() throws Exception {
      connect();
      binding.acquire(R1);
      CountDownLatch unbinding = new CountDownLatch(1);
      channel.onUnbind.put(
          R1,
          room -> {
            unbinding.countDown();
            try {
              Thread.sleep(300);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          });
      Future<?> release = threads.submit(() -> binding.release(R1));
      await(unbinding);

      BindStatus status = binding.acquire(R1);
      release.get(5, TimeUnit.SECONDS);

      assertThat(status).isEqualTo(BindStatus.UNCONFIRMED);
      assertThat(channel.binds(R1)).isEqualTo(1);
      assertThat(binding.references(R1)).isEqualTo(1);

      assertThat(binding.retryUnconfirmed()).isEqualTo(1);
      assertThat(binding.confirmed(R1)).isTrue();
      assertThat(channel.bound).containsExactly(R1);
    }

    @Test
    @DisplayName("풀기가 방 잠금을 1초 안에 못 잡으면 풀기 대기로 두고 돌아가며, 재시도가 풀고 방 상태를 지운다")
    void defersUnbindWhenRoomLockIsHeld() throws Exception {
      connect();
      binding.acquire(R1);
      state.consumeOpened(new Object());
      CountDownLatch rebinding = new CountDownLatch(1);
      CountDownLatch letRebindFinish = new CountDownLatch(1);
      channel.onBind.put(
          R1,
          room -> {
            rebinding.countDown();
            await(letRebindFinish);
          });
      Future<Integer> rebind = threads.submit(binding::rebindAll);
      await(rebinding);

      long started = System.nanoTime();
      binding.release(R1);
      long took = millisSince(started);

      assertThat(took).isBetween(900L, 1200L);
      assertThat(binding.tracked(R1)).isTrue();
      assertThat(channel.unbinds(R1)).isZero();

      channel.onBind.remove(R1);
      letRebindFinish.countDown();
      rebind.get(5, TimeUnit.SECONDS);
      assertThat(binding.retryUnconfirmed()).isZero();
      assertThat(channel.unbinds(R1)).isEqualTo(1);
      assertThat(binding.tracked(R1)).isFalse();
      assertThat(channel.bound).isEmpty();
    }
  }

  @Nested
  @DisplayName("브로커가 끊겼거나 확인하지 않을 때")
  class Unconfirmed {

    @Test
    @DisplayName("소비 연결이 끊긴 동안의 묶기는 10ms 안에 미확인으로 돌아오고 참조만 오르며 브로커를 부르지 않는다 — 다시 붙으면 전부 다시 묶는다")
    void countsReferenceWhileDisconnected() {
      long started = System.nanoTime();
      BindStatus status = binding.acquire(R1);
      long took = millisSince(started);

      assertThat(status).isEqualTo(BindStatus.UNCONFIRMED);
      assertThat(took).isLessThanOrEqualTo(10);
      assertThat(binding.references(R1)).isEqualTo(1);
      assertThat(channel.calls).isEmpty();

      connect();
      assertThat(binding.rebindAll()).isEqualTo(1);
      assertThat(binding.confirmed(R1)).isTrue();
      assertThat(channel.bound).containsExactly(R1);
    }

    @Test
    @DisplayName("바인드가 실패하면 예외 없이 미확인으로 돌아오고 참조는 남으며 WARN bridge.bind.failed를 남긴다 — 재시도가 묶는다")
    void keepsReferenceWhenBindFails() {
      connect();
      channel.onBind.put(
          R1,
          room -> {
            throw new AmqpIOException(new IOException("timeout"));
          });

      try (CapturedLogs logs = CapturedLogs.of(RabbitRoomBinding.class)) {
        assertThat(binding.acquire(R1)).isEqualTo(BindStatus.UNCONFIRMED);

        assertThat(logs.events())
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.level()).isEqualTo("WARN");
                  assertThat(event.message()).isEqualTo("bridge.bind.failed");
                  assertThat(event.keyValues())
                      .containsEntry("roomId", R1)
                      .containsEntry("op", "bind")
                      .containsEntry("result", "IOException");
                });
      }
      assertThat(binding.references(R1)).isEqualTo(1);
      assertThat(binding.confirmed(R1)).isFalse();

      channel.onBind.remove(R1);
      assertThat(binding.retryUnconfirmed()).isEqualTo(1);
      assertThat(binding.confirmed(R1)).isTrue();
      assertThat(channel.redeclares).hasValue(0);
    }

    @Test
    @DisplayName("큐가 없다는 거부(NOT_FOUND)로 실패했으면 재시도는 자원을 다시 선언한 뒤 묶는다")
    void redeclaresBeforeRetryAfterNotFound() {
      connect();
      channel.onBind.put(
          R1,
          room -> {
            throw new AmqpIOException(
                new IOException(
                    new ShutdownSignalException(
                        false,
                        false,
                        new AMQP.Channel.Close.Builder()
                            .replyCode(404)
                            .replyText("NOT_FOUND")
                            .build(),
                        null)));
          });
      binding.acquire(R1);
      channel.onBind.remove(R1);
      channel.calls.clear();

      assertThat(binding.retryUnconfirmed()).isEqualTo(1);

      assertThat(channel.calls).containsExactly("redeclare", "bind " + R1);
    }

    @Test
    @DisplayName("미확인 방이 없으면 재시도는 브로커를 부르지 않는다")
    void retryDoesNothingWhenAllConfirmed() {
      connect();
      binding.acquire(R1);
      channel.calls.clear();

      assertThat(binding.retryUnconfirmed()).isZero();
      assertThat(channel.calls).isEmpty();
    }

    @Test
    @DisplayName("연결이 바뀌면 확인했던 방도 미확인이 되고, 다음 묶기가 다시 바인드한다")
    void generationChangeUnconfirms() {
      connect();
      binding.acquire(R1);
      assertThat(binding.confirmed(R1)).isTrue();

      state.consumeOpened(new Object());

      assertThat(binding.confirmed(R1)).isFalse();
      assertThat(bindingsGauge()).isZero();
      assertThat(binding.acquire(R1)).isEqualTo(BindStatus.CONFIRMED);
      assertThat(channel.binds(R1)).isEqualTo(2);
      assertThat(binding.references(R1)).isEqualTo(2);
    }

    @Test
    @DisplayName("다시 묶기는 이미 확인된 방도 다시 바인드한다 — 큐가 새로 선언됐을 수 있다")
    void rebindAllRebindsConfirmedRooms() {
      connect();
      binding.acquire(R1);
      binding.acquire(R2);
      channel.calls.clear();

      assertThat(binding.rebindAll()).isEqualTo(2);

      assertThat(channel.calls).containsExactlyInAnyOrder("bind " + R1, "bind " + R2);
    }

    @Test
    @DisplayName("소비 연결이 끊긴 동안 마지막 풀기는 브로커를 부르지 않고 방 상태만 지운다(큐가 연결과 함께 사라졌다)")
    void dropsStateWithoutUnbindWhileDisconnected() {
      Object connection = new Object();
      state.consumeOpened(connection);
      binding.acquire(R1);
      state.consumeClosed(connection, "closed");
      channel.calls.clear();

      binding.release(R1);

      assertThat(channel.calls).isEmpty();
      assertThat(binding.tracked(R1)).isFalse();
    }

    @Test
    @DisplayName("풀기가 실패해도 WARN을 남기고 방 상태는 지운다")
    void dropsStateWhenUnbindFails() {
      connect();
      binding.acquire(R1);
      channel.onUnbind.put(
          R1,
          room -> {
            throw new AmqpIOException(new IOException("closed"));
          });

      try (CapturedLogs logs = CapturedLogs.of(RabbitRoomBinding.class)) {
        binding.release(R1);

        assertThat(logs.warnings()).containsExactly("bridge.bind.failed");
      }
      assertThat(binding.tracked(R1)).isFalse();
    }
  }

  @Nested
  @DisplayName("종료 중")
  class Stopping {

    @Test
    @DisplayName("종료 단계에 들어간 뒤의 묶기는 참조 수만 올리고, 마지막 풀기도 브로커를 부르지 않는다")
    void countsReferencesOnly() {
      connect();
      state.stopping(true);

      assertThat(binding.acquire(R1)).isEqualTo(BindStatus.UNCONFIRMED);
      assertThat(binding.references(R1)).isEqualTo(1);
      binding.release(R1);

      assertThat(channel.calls).isEmpty();
      assertThat(binding.tracked(R1)).isFalse();
      assertThat(binding.retryUnconfirmed()).isZero();
    }

    @Test
    @DisplayName("종료 단계 전에 확인된 방은 종료 중에도 확인으로 돌아온다")
    void stillReportsConfirmedRooms() {
      connect();
      binding.acquire(R1);
      state.stopping(true);

      assertThat(binding.acquire(R1)).isEqualTo(BindStatus.CONFIRMED);
      assertThat(channel.binds(R1)).isEqualTo(1);
    }
  }
}
