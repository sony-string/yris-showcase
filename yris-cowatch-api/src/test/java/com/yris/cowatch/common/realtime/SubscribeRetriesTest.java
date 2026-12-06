package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.support.MessageBuilder;

/** 재시도 대기 — 가짜 타이머(예약 간격을 적고 테스트가 직접 쏜다)와 가짜 시계, 다시 넣은 SUBSCRIBE를 늘 실패로 돌려보내는 채널. */
class SubscribeRetriesTest {

  private static final String SESSION = "s-1";
  private static final String SUBSCRIPTION = "sub-1";

  private final List<Duration> delays = new CopyOnWriteArrayList<>();
  private final BlockingQueue<Runnable> armed = new LinkedBlockingQueue<>();
  private final BlockingQueue<Message<?>> reinjected = new LinkedBlockingQueue<>();
  private final AtomicLong now = new AtomicLong();

  private final RealtimeTimer timer =
      new RealtimeTimer(null, null, null) {
        @Override
        ScheduledFuture<?> schedule(Runnable task, Duration delay) {
          delays.add(delay);
          armed.add(task);
          return mock(ScheduledFuture.class);
        }
      };

  private final MessageChannel channel =
      (message, timeout) -> {
        reinjected.add(message);
        return true;
      };

  private final SubscribeRetries retries =
      new SubscribeRetries(
          timer,
          new RealtimeProperties.SubscribeRetry(
              List.of(
                  Duration.ofMillis(500),
                  Duration.ofSeconds(1),
                  Duration.ofSeconds(2),
                  Duration.ofSeconds(4),
                  Duration.ofSeconds(8)),
              Duration.ofSeconds(10),
              0.2,
              15,
              1000,
              2,
              100,
              Duration.ofSeconds(1)),
          new RetryBackoff(
              List.of(
                  Duration.ofMillis(500),
                  Duration.ofSeconds(1),
                  Duration.ofSeconds(2),
                  Duration.ofSeconds(4),
                  Duration.ofSeconds(8)),
              Duration.ofSeconds(10),
              0.2,
              () -> ThreadLocalRandom.current().nextDouble()),
          channel,
          now::get,
          new SimpleMeterRegistry());

  private final Message<byte[]> subscribe = MessageBuilder.withPayload(new byte[0]).build();

  @AfterEach
  void stop() {
    retries.stop();
  }

  /** 타이머에 걸린 다음 일을 쏘고, 다시 넣은 SUBSCRIBE를 받아 그 대기를 소비해 돌려준다. */
  private SubscribeRetries.Wait fireAndConsume() throws InterruptedException {
    armed.take().run();
    Message<?> retry = reinjected.poll(5, TimeUnit.SECONDS);
    assertThat(retry).isNotNull();
    return retries.consume(
        SESSION, SUBSCRIPTION, (String) retry.getHeaders().get(SubscribeRetries.TOKEN));
  }

  @Test
  @DisplayName("저장소 실패가 이어지면 예약 간격이 0.5·1·2·4·8·10·10초이고 각각 ±20% 안이다")
  void backsOffWhileFailing() throws Exception {
    retries.start();
    assertThat(retries.schedule(SESSION, SUBSCRIPTION, subscribe, 0)).isTrue();

    for (int i = 0; i < 6; i++) {
      now.addAndGet(Duration.ofSeconds(20).toNanos());
      SubscribeRetries.Wait wait = fireAndConsume();
      assertThat(wait).isNotNull();
      retries.noteTransientFailure();
      assertThat(retries.schedule(SESSION, SUBSCRIPTION, wait.message, wait.attempt + 1)).isTrue();
    }

    List<Long> bases = List.of(500L, 1000L, 2000L, 4000L, 8000L, 10000L, 10000L);
    assertThat(delays).hasSize(bases.size());
    for (int i = 0; i < bases.size(); i++) {
      assertThat(delays.get(i).toMillis())
          .as("예약 %d", i + 1)
          .isBetween(Math.round(bases.get(i) * 0.8), Math.round(bases.get(i) * 1.2));
    }
  }

  @Test
  @DisplayName("다시 넣은 SUBSCRIBE는 원 메시지에 재투입 표시 헤더를 붙인 것이다")
  void marksReinjectedMessage() throws Exception {
    retries.start();
    retries.schedule(SESSION, SUBSCRIPTION, subscribe, 0);

    armed.take().run();

    Message<?> retry = reinjected.poll(5, TimeUnit.SECONDS);
    assertThat(retry.getHeaders().get(SubscribeRetries.TOKEN)).isInstanceOf(String.class);
    assertThat(retry.getPayload()).isSameAs(subscribe.getPayload());
  }

  @Test
  @DisplayName("때가 됐을 때 이 서버의 구독 처리에서 방금 순간 장애가 났으면 넣지 않고 다음 간격으로 미룬다")
  void defersRightAfterAnotherFailure() throws Exception {
    retries.start();
    retries.schedule(SESSION, SUBSCRIPTION, subscribe, 0);
    now.addAndGet(Duration.ofMillis(400).toNanos());
    retries.noteTransientFailure();
    now.addAndGet(Duration.ofMillis(100).toNanos());

    armed.take().run();

    assertThat(reinjected.poll(200, TimeUnit.MILLISECONDS)).isNull();
    assertThat(delays).hasSize(2);
    assertThat(delays.get(1).toMillis()).isBetween(800L, 1200L);
    assertThat(retries.pending()).isEqualTo(1);
  }

  @Test
  @DisplayName("취소된 대기의 재투입 표시는 소비되지 않는다 — 늦게 도착한 옛 재투입은 버려진다")
  void ignoresCancelledToken() throws Exception {
    retries.start();
    retries.schedule(SESSION, SUBSCRIPTION, subscribe, 0);
    armed.take().run();
    Message<?> retry = reinjected.poll(5, TimeUnit.SECONDS);

    retries.cancel(SESSION, SUBSCRIPTION);

    assertThat(
            retries.consume(
                SESSION, SUBSCRIPTION, (String) retry.getHeaders().get(SubscribeRetries.TOKEN)))
        .isNull();
  }
}
