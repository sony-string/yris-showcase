package com.yris.cowatch.common.realtime;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * 실시간 연결 설정({@code yris.realtime.*}). 값은 {@code application.yaml}에 두고 테스트만 줄인다.
 *
 * <p>연결 상한·채널 스레드·송신 한도는 초기값이다 — 부하 실험 뒤 설정만 바꾼다.
 *
 * @param allowedOrigins 핸드셰이크 허용 Origin(패턴 가능, {@code stub}은 {@code *}). 방 REST의 CORS 목록과 별개다
 * @param maxConnections 이 서버의 열린 소켓 상한 — 넘는 업그레이드는 503
 * @param restMaxConcurrent 이 서버가 동시에 처리하는 REST 요청 상한 — 넘는 요청은 기다리지 않고 503. 요청 스레드 가운데 나머지는 실시간
 *     수신·송신 완료 알림 몫이다
 * @param inboundThreads 수신 채널 실행기 스레드 수
 * @param outboundThreads 송신 채널 실행기 스레드 수
 * @param sendTimeLimit 한 세션 송신이 막혀도 기다리는 상한
 * @param sendBufferLimit 한 세션 송신 버퍼 상한
 * @param connectTimeout 업그레이드 뒤 CONNECT를 기다리는 시간 — 넘으면 4500으로 닫는다
 * @param connectTimeoutCheck CONNECT 대기 검사 주기
 * @param heartbeat 서버 하트비트(송신·수신 ms)
 * @param maxRoomsPerConnection 한 연결이 구독하는 방 수 상한
 * @param maxConnectionsPerUser 이 서버의 같은 사용자 연결 수 상한 — 넘으면 가장 이른 연결을 1008로 닫는다
 * @param rate 수신 속도 한도
 * @param subscribeRetry 방 구독 순간 장애의 재시도
 * @param audit 로컬 세션 감사
 * @param drain 재배포 나눠 닫기
 * @param metrics 지표 반출
 */
@Validated
@ConfigurationProperties("yris.realtime")
public record RealtimeProperties(
    @NotNull List<String> allowedOrigins,
    @Min(1) int maxConnections,
    @Min(1) int restMaxConcurrent,
    @Min(1) int inboundThreads,
    @Min(1) int outboundThreads,
    @NotNull Duration sendTimeLimit,
    @NotNull DataSize sendBufferLimit,
    @NotNull Duration connectTimeout,
    @NotNull Duration connectTimeoutCheck,
    @Min(1) long heartbeat,
    @Min(1) int maxRoomsPerConnection,
    @Min(1) int maxConnectionsPerUser,
    @Valid @NotNull Rate rate,
    @Valid @NotNull SubscribeRetry subscribeRetry,
    @Valid @NotNull Audit audit,
    @Valid @NotNull Drain drain,
    @Valid @NotNull Metrics metrics) {

  /**
   * 연결마다 토큰 버킷.
   *
   * @param refillPerSecond 초당 보충
   * @param capacity 순간 허용(버킷 용량)
   * @param overflowLimit 넘침 구간이 이보다 길면 1008
   * @param extremePerSecond 1초 고정 창의 도착(버림 포함)이 이보다 많으면 곧바로 1008
   */
  public record Rate(
      @Min(1) int refillPerSecond,
      @Min(1) int capacity,
      @NotNull Duration overflowLimit,
      @Min(1) int extremePerSecond) {}

  /**
   * 방 구독 재시도.
   *
   * @param intervals 차례대로 쓰는 간격
   * @param maxInterval 간격을 다 쓴 뒤 계속 쓰는 간격
   * @param jitter 간격마다 섞는 흔들림 비율(±)
   * @param maxPendingPerConnection 연결당 대기 상한
   * @param maxPending 서버 전체 대기 상한
   * @param threads 재투입 실행기 스레드 수
   * @param queueCapacity 재투입 실행기 대기열
   * @param deferAfterFailure 이 서버의 구독 처리에서 방금 순간 장애가 났으면 재투입을 다음 간격으로 미루는 창
   */
  public record SubscribeRetry(
      @NotEmpty List<Duration> intervals,
      @NotNull Duration maxInterval,
      @DecimalMin("0.0") @DecimalMax("1.0") double jitter,
      @Min(1) int maxPendingPerConnection,
      @Min(1) int maxPending,
      @Min(1) int threads,
      @Min(1) int queueCapacity,
      @NotNull Duration deferAfterFailure) {}

  /**
   * @param period 감사 주기(고정 지연)
   */
  public record Audit(@NotNull Duration period) {}

  /**
   * @param duration 나눠 닫는 전체 시간
   * @param interval 묶음 간격
   */
  public record Drain(@NotNull Duration duration, @NotNull Duration interval) {}

  /**
   * @param cloudwatch CloudWatch 반출(연결 수 게이지 하나)
   */
  public record Metrics(@Valid @NotNull CloudWatch cloudwatch) {}

  /**
   * @param enabled 켤 때만 CloudWatch 레지스트리를 만든다(prod만)
   * @param namespace 네임스페이스 — 배포 작업의 {@code PutMetricData} 권한 조건 값
   */
  public record CloudWatch(boolean enabled, String namespace) {}
}
