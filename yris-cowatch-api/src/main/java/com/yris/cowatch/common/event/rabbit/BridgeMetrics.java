package com.yris.cowatch.common.event.rabbit;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.function.ToDoubleFunction;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 서버 간 브리지 지표({@code yris.bridge.} 접두) — 이름·태그를 한 곳에 둔다. 사용자·방 ID는 태그에 싣지 않는다.
 *
 * <p>부하 검증에서 실시간이 빠졌을 때 브리지가 버린 것인지 그 뒤 처리가 밀린 것인지 가르는 근거다. 채팅 전달 실패는 여기가 아니라 실시간 연결 지표({@code
 * yris.realtime.chat.delivery.failed})로 센다 — 같은 서버 안 전달과 다른 서버에서 받은 전달이 한 이름을 쓴다.
 *
 * <p>게이지는 값을 읽을 대상을 약하게 잡는다(Micrometer 기본). 값을 읽는 람다가 빈을 붙잡으면, 레지스트리가 남아 있는 한 그 빈과 빈이 가리키는 문맥 전체가
 * 힙에서 빠지지 않는다.
 */
@Component
@Profile("!stub")
public class BridgeMetrics {

  static final String PREFIX = "yris.bridge.";

  private final MeterRegistry meters;

  public BridgeMetrics(MeterRegistry meters) {
    this.meters = meters;
    // 태그 값이 정해진 카운터는 미리 등록한다 — 0부터 보이고, 발행 경로의 첫 집계가 등록 비용을 치르지 않는다.
    for (String reason : List.of("disconnected", "queue-full", "stale", "error")) {
      meters.counter(PREFIX + "publish.failed", "reason", reason);
    }
    for (String reason : List.of("overflow", "ttl")) {
      meters.counter(PREFIX + "dropped", "reason", reason);
    }
    for (String trigger : List.of("connect", "consumer-restart", "retry")) {
      meters.counter(PREFIX + "rebind", "trigger", trigger);
    }
    for (String queue : List.of("realtime", "control")) {
      meters.counter(PREFIX + "invalid", "queue", queue);
    }
  }

  /**
   * 실시간 이벤트를 내보내지 못했다.
   *
   * @param reason {@code disconnected}·{@code queue-full}·{@code stale}·{@code error}
   */
  void publishFailed(String reason) {
    meters.counter(PREFIX + "publish.failed", "reason", reason).increment();
  }

  /**
   * 같은 사유로 여러 건을 한 번에 센다.
   *
   * @param reason {@link #publishFailed(String)}와 같다
   */
  void publishFailed(String reason, int count) {
    if (count > 0) {
      meters.counter(PREFIX + "publish.failed", "reason", reason).increment(count);
    }
  }

  /**
   * 이 서버의 실시간 큐가 메시지를 버렸다.
   *
   * @param reason {@code overflow}(길이 상한)·{@code ttl}(오래됨)
   */
  void dropped(String reason) {
    meters.counter(PREFIX + "dropped", "reason", reason).increment();
  }

  /**
   * 낸 서버가 이벤트를 만든 때부터 이 서버가 내보내기 직전까지 걸린 시간.
   *
   * @param domain {@code room}·{@code sync}·{@code chat}·{@code tier}
   */
  void lag(String domain, Duration elapsed) {
    meters.timer(PREFIX + "lag", "domain", domain).record(elapsed);
  }

  /**
   * 제어 발행 한 번의 결과와 걸린 시간.
   *
   * @param kind {@code revoke}·{@code end}
   * @param result {@code ack}·{@code nack}·{@code timeout}·{@code disconnected}·{@code
   *     blocked}·{@code error}
   */
  void controlConfirm(String kind, String result, Duration elapsed) {
    meters.timer(PREFIX + "control.confirm", "kind", kind, "result", result).record(elapsed);
  }

  /**
   * 방 바인딩을 다시 묶었다 — 한 번에 하나라도 묶인 회차만 센다.
   *
   * @param trigger {@code connect}·{@code consumer-restart}·{@code retry}
   */
  void rebind(String trigger) {
    meters.counter(PREFIX + "rebind", "trigger", trigger).increment();
  }

  /**
   * 모양이 틀린 메시지를 버렸다.
   *
   * @param queue {@code realtime}·{@code control}
   */
  void invalid(String queue) {
    meters.counter(PREFIX + "invalid", "queue", queue).increment();
  }

  /** 실시간 발행 대기열 길이. */
  <T> void publishQueue(T queue, ToDoubleFunction<T> size) {
    Gauge.builder(PREFIX + "publish.queue", queue, size).register(meters);
  }

  /** 브로커가 확인한 방 바인딩 수. */
  <T> void bindings(T binding, ToDoubleFunction<T> confirmed) {
    Gauge.builder(PREFIX + "bindings", binding, confirmed).register(meters);
  }

  /**
   * 브로커 연결 여부(0·1).
   *
   * @param connection {@code publish}·{@code consume}
   */
  <T> void connected(String connection, T state, ToDoubleFunction<T> value) {
    Gauge.builder(PREFIX + "connected", state, value)
        .tag("connection", connection)
        .register(meters);
  }
}
