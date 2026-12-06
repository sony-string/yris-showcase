package com.yris.cowatch.room.service;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 방 도메인 설정값 — {@code yris.room.*}.
 *
 * @param hostRoomLimit 내가 방장인 열린 방의 상한
 * @param titleMaxLength 방제 최대 길이(코드 포인트)
 * @param createLockTtl 사용자별 생성 잠금 수명
 * @param endedRoomRetention 끝난 방을 {@code ENDED}로 답하는 기간 — 지나면 없는 방이다
 * @param record 참여 기록 반영
 * @param joinAttempts 비번방 입장 코드 시도 제한
 */
@Validated
@ConfigurationProperties("yris.room")
public record RoomProperties(
    @Min(1) int hostRoomLimit,
    @Min(1) int titleMaxLength,
    @NotNull Duration createLockTtl,
    @NotNull Duration endedRoomRetention,
    @Valid @NotNull Record record,
    @Valid @NotNull JoinAttempts joinAttempts) {

  /**
   * 참여 기록 반영 설정.
   *
   * @param retryDelays 쓰기 실패 뒤 재시도 간격 — 개수가 곧 재시도 횟수다
   * @param pendingFlushInterval 보류 목록 반영 주기
   * @param maxThreads 기록 스레드 최대 수 — 기록 쓰기가 DB 연결을 이 수보다 많이 쓰지 않는다
   * @param queueCapacity 기록 대기열 길이. 넘치면 제출을 거절하고 보류 목록에 넣는다
   * @param keepAlive 쉬는 기록 스레드를 거두는 시간
   * @param drainTimeout 종료 때 대기열을 비우는 한도
   */
  public record Record(
      @NotEmpty List<Duration> retryDelays,
      @NotNull Duration pendingFlushInterval,
      @Min(1) int maxThreads,
      @Min(1) int queueCapacity,
      @NotNull Duration keepAlive,
      @NotNull Duration drainTimeout) {}

  /**
   * 비번방 입장 코드 시도 제한 — 사용자마다 모든 비번방에서 틀린 횟수를 고정 창 안에서 합산한다.
   *
   * @param limit 창 안에 틀릴 수 있는 횟수 — 닿으면 대조 없이 거절한다
   * @param window 창 길이 — 첫 틀림부터 잰다
   */
  public record JoinAttempts(@Min(1) int limit, @NotNull Duration window) {}
}
