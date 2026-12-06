package com.yris.cowatch.presence.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 접속 상태 설정값 — {@code yris.presence.*}.
 *
 * @param gracePeriod 방장 유예 — 방장의 마지막 연결이 끊긴 뒤 위임까지. 운영에서 바꾸지 않는다
 * @param emptyPeriod 빈 방 — 접속자가 0이 된 뒤 종료까지. 운영에서 바꾸지 않는다
 * @param sweep 타이머 스윕
 * @param retryDelay 처리기가 다시 하자고 하거나 예외면 원소를 미루는 시간
 * @param timerLockTtl 방 처리 잠금 수명 — 평상 처리는 1초 안이다. 겹쳐도 결과가 같아 중복 작업만 줄이는 값
 * @param heartbeat 생존 갱신
 * @param reserveDelay 확인 발행 예약 — 첫·마지막 연결과 방장 변경 뒤 이만큼 뒤에 발행을 확인한다
 * @param publish 발행 실행기
 * @param retry 재시도 목록
 * @param deadInstance 죽은 서버 정리
 * @param scheduling 주기 작업
 * @param handover 방장 위임
 * @param hostBroadcast 방장 변경 방송 실행기
 */
@Validated
@ConfigurationProperties("yris.presence")
public record PresenceProperties(
    @NotNull Duration gracePeriod,
    @NotNull Duration emptyPeriod,
    @Valid @NotNull Sweep sweep,
    @NotNull Duration retryDelay,
    @NotNull Duration timerLockTtl,
    @Valid @NotNull Heartbeat heartbeat,
    @NotNull Duration reserveDelay,
    @Valid @NotNull Publish publish,
    @Valid @NotNull Retry retry,
    @Valid @NotNull DeadInstance deadInstance,
    @Valid @NotNull Scheduling scheduling,
    @Valid @NotNull Handover handover,
    @Valid @NotNull HostBroadcast hostBroadcast) {

  /**
   * @param interval 앞 틱이 끝난 뒤 다음 틱까지
   * @param batch 한 틱에 꺼내는 마감 지난 원소 수
   */
  public record Sweep(@NotNull Duration interval, @Min(1) int batch) {}

  /**
   * @param interval 생존 갱신 주기(고정 간격 — 스윕이 처리기에 묶여도 밀리지 않는다)
   * @param deadAfter 마지막 갱신이 이보다 오래된 다른 서버를 죽은 서버로 정리한다
   * @param rebuildAfter 자기 점수가 이보다 오래됐으면 재구축한다 — 서버 사이 시계 오차 여유만큼 {@code deadAfter}보다 작게
   */
  public record Heartbeat(
      @NotNull Duration interval, @NotNull Duration deadAfter, @NotNull Duration rebuildAfter) {

    /**
     * @return 재구축 기준이 죽은 서버 기준보다 작은지
     */
    @AssertTrue(message = "rebuild-after는 dead-after보다 작아야 합니다")
    public boolean isRebuildBeforeDead() {
      return rebuildAfter == null || deadAfter == null || rebuildAfter.compareTo(deadAfter) < 0;
    }
  }

  /**
   * @param threads 발행 실행기 스레드 수
   * @param queue 발행 실행기 대기열 — 차면 요청을 버리고 스윕이 예약을 잇는다
   */
  public record Publish(@Min(1) int threads, @Min(1) int queue) {}

  /**
   * @param maxPairs 재시도 목록 상한 — 닿으면 목록을 비우고 재동기화한다
   * @param batch 한 틱에 맞추는 쌍 수
   */
  public record Retry(@Min(1) int maxPairs, @Min(1) int batch) {}

  /**
   * @param batch 한 조각(스크립트 한 번)에 지우는 쌍 수
   */
  public record DeadInstance(@Min(1) int batch) {}

  /**
   * @param enabled 스윕·생존 갱신을 주기로 돌릴지 — 테스트는 끄고 직접 부른다
   */
  public record Scheduling(boolean enabled) {}

  /**
   * @param maxAttempts 한 번의 위임 처리에서 방장 교체를 부르는 최대 횟수 — 앞쪽 후보와 맨 뒤로 미룬 후보를 합쳐 센다. 후보 읽기는 이 값과 무관하게
   *     접속 중인 후보를 모두 읽는다
   */
  public record Handover(@Min(1) int maxAttempts) {}

  /**
   * @param queueCapacity 방장 변경 방송 실행기(스레드 하나) 대기열 — 차면 그 사건은 방송하지 않는다
   */
  public record HostBroadcast(@Min(1) int queueCapacity) {}
}
