package com.yris.cowatch.presence.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 빈 방·회차 완료 종료 설정값 — 접속 상태와 같은 {@code yris.presence.*} 아래의 1분 대조·종료 실행기·회차 완료 재시도. 빈 방 기간은 접속 상태
 * 설정의 {@code empty-period}를 쓴다.
 *
 * @param reconcile 1분 대조
 * @param roomClose 종료 실행기
 * @param episodeCompleted 회차 완료 종료
 */
@Validated
@ConfigurationProperties("yris.presence")
public record RoomCloseProperties(
    @Valid @NotNull Reconcile reconcile,
    @Valid @NotNull RoomClose roomClose,
    @Valid @NotNull EpisodeCompleted episodeCompleted) {

  /**
   * @param enabled 주기 실행을 켤지 — 테스트는 끄고 한 회차를 직접 부른다
   * @param interval 앞 회차가 끝난 뒤 다음 회차까지
   * @param initialDelay 기동 뒤 첫 회차까지 — 로비 대조가 먼저 돌아 복구한 방의 방 상태를 채우게 로비 첫 대조보다 길게
   * @param lockTtl 대조 잠금 수명 — 주기와 같게 둔다. 성공한 회차는 풀지 않아 여러 대가 떠도 클러스터 전체에서 주기마다 한 번 돈다
   * @param newRoomGrace 생성 뒤 이만큼 지나지 않은 방은 불변식을 맞추지 않는다 — 생성 리스너가 막 걸고 있을 수 있다
   * @param statusBatch 상태 조회 한 번에 넣는 방 수
   */
  public record Reconcile(
      boolean enabled,
      @NotNull Duration interval,
      @NotNull Duration initialDelay,
      @NotNull Duration lockTtl,
      @NotNull Duration newRoomGrace,
      @Min(1) int statusBatch) {}

  /**
   * @param executor 종료 알림·청소와 회차 완료 비교가 도는 실행기
   */
  public record RoomClose(@Valid @NotNull Executor executor) {}

  /**
   * @param poolSize 스레드 수(코어 = 최대)
   * @param queueCapacity 대기열 — 차면 작업을 버린다(감사와 대조가 거둔다)
   */
  public record Executor(@Min(1) int poolSize, @Min(1) int queueCapacity) {}

  /**
   * @param retryDelays 처음부터 다시 하기 전 기다리는 간격 — 길이만큼 다시 한다
   */
  public record EpisodeCompleted(@NotEmpty List<@NotNull Duration> retryDelays) {}
}
