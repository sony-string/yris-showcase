package com.yris.cowatch.common.realtime;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * 실시간 연결 지표({@code yris.realtime.} 접두) — 이름·태그를 한 곳에 둔다. 사용자·방 ID는 태그에 싣지 않는다.
 *
 * <p>연결 수립·종료·보호 종료는 로그 없이 이 지표로만 센다. 게이지({@code connections}·{@code subscribe.retry.pending})는 값을
 * 가진 쪽이 등록한다.
 */
@Component
public class RealtimeMetrics {

  static final String PREFIX = "yris.realtime.";

  /** 열린 소켓 수 게이지 — CloudWatch로 반출하는 유일한 지표. */
  public static final String CONNECTIONS = PREFIX + "connections";

  private final MeterRegistry meters;

  public RealtimeMetrics(MeterRegistry meters) {
    this.meters = meters;
  }

  MeterRegistry registry() {
    return meters;
  }

  /**
   * @param result {@code ok}·{@code unauthenticated}·{@code heartbeat-required}
   */
  void connect(String result) {
    meters.counter(PREFIX + "connect", "result", result).increment();
  }

  /**
   * @param reason 서버가 닫았으면 그 사유, 클라이언트 1000·1001은 {@code client}, 나머지는 {@code other}
   */
  void closed(String reason) {
    meters.counter(PREFIX + "closed", "reason", reason).increment();
  }

  void upgradeRejected() {
    meters.counter(PREFIX + "upgrade.rejected").increment();
  }

  /**
   * @param reason {@code rate}·{@code destination}·{@code room-limit}·{@code not-a-member}·{@code
   *     closing}
   */
  void dropped(String reason) {
    meters.counter(PREFIX + "frames.dropped", "reason", reason).increment();
  }

  /**
   * @param result {@code ok}·{@code rejected}·{@code retry}·{@code retry-overflow}·{@code error}
   */
  void subscribe(String result) {
    meters.counter(PREFIX + "subscribe", "result", result).increment();
  }

  void bindingUnconfirmed() {
    meters.counter(PREFIX + "binding.unconfirmed").increment();
  }

  /**
   * @param reason {@code kicked}·{@code not-a-member}·{@code ended}
   */
  void auditDetached(String reason) {
    meters.counter(PREFIX + "audit.detached", "reason", reason).increment();
  }

  void auditFailed() {
    meters.counter(PREFIX + "audit.failed").increment();
  }

  /**
   * @param hook {@code released}·{@code disconnected}
   */
  void hookFailed(String hook) {
    meters.counter(PREFIX + "hook.failed", "hook", hook).increment();
  }

  /** 채팅 전달 실패 — 서버 간 브리지의 원격 전달 실패도 같은 이름으로 센다. */
  public void chatDeliveryFailed() {
    meters.counter(PREFIX + "chat.delivery.failed").increment();
  }
}
