package com.yris.cowatch.common.event.rabbit;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 서버 간 브리지 설정({@code yris.bridge.*}). 값은 {@code application.yaml}에 둔다.
 *
 * <p>브로커 접속·하트비트·채널 수 같은 연결 설정은 {@code spring.rabbitmq.*}에 있다. 실시간 큐 길이·TTL은 다른 서버와 맞아야 하는 고정값이라
 * 설정으로 열지 않는다(인수가 다르면 브로커가 재선언을 거부한다).
 *
 * @param publish 실시간 발행 대기열
 * @param control 제어 발행
 * @param rebind 미확인 방 다시 묶기
 * @param publisherReopenInterval 끊긴 발행 연결을 다시 여는 간격
 * @param shutdown 종료
 * @param handshakeTimeout 브로커 연결의 AMQP 핸드셰이크 한도(소비·발행 연결) — 소켓 읽기 대기는 이 값, 핸드셰이크 단계마다 브로커 응답 대기는 이
 *     값의 절반이다. 종료 중 남은 경로가 연결을 다시 열려 할 때의 최악을 줄인다
 */
@Validated
@ConfigurationProperties("yris.bridge")
public record BridgeProperties(
    @Valid @NotNull Publish publish,
    @Valid @NotNull Control control,
    @Valid @NotNull Rebind rebind,
    @NotNull Duration publisherReopenInterval,
    @Valid @NotNull Shutdown shutdown,
    @NotNull Duration handshakeTimeout) {

  /**
   * 실시간 발행 대기열.
   *
   * @param queueCapacity 대기열 길이 — 차면 새 이벤트를 버린다
   * @param maxAge 넣은 지 이보다 오래된 이벤트는 보내지 않고 버린다
   */
  public record Publish(@Min(1) int queueCapacity, @NotNull Duration maxAge) {}

  /**
   * 제어 발행.
   *
   * @param confirmTimeout 브로커 확인을 기다리는 상한 — 넘으면 발행 실패다
   */
  public record Control(@NotNull Duration confirmTimeout) {}

  /**
   * 미확인 방 다시 묶기.
   *
   * @param retryInterval 재시도 간격
   */
  public record Rebind(@NotNull Duration retryInterval) {}

  /**
   * 종료.
   *
   * @param publishDrain 빈이 없어질 때 실시간 발행 대기열을 비우는 상한
   */
  public record Shutdown(@NotNull Duration publishDrain) {}
}
