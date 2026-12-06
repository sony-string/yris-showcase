package com.yris.cowatch.sync.service;

import com.yris.cowatch.sync.repository.SyncOpArgs;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 동기화 설정값 — {@code yris.sync.*}. 값의 정본은 SPEC §2·§5다.
 *
 * @param interval 방장 보고 간격 n(SPEC §5.7)
 * @param silence 침묵 예약
 * @param load 부하 단계 — 브리지 발행 대기열 게이지 임계
 * @param hostGrace 방장 유예 길이 — 방송·조회의 {@code hostGraceMs}. 값은 {@code ${yris.presence.grace-period}}
 *     자리표시자로 받는다(접속 상태 설정 클래스를 가져오지 않는다)
 * @param sweep 침묵 스윕
 * @param retryDelay 침묵 처리에서 예상 못 한 예외가 난 원소를 미루는 시간
 * @param hostChanged 방장 교체·방 끝 사건 실행기
 * @param scheduling 주기 작업
 */
@Validated
@ConfigurationProperties("yris.sync")
public record SyncProperties(
    @Valid @NotNull Interval interval,
    @Valid @NotNull Silence silence,
    @Valid @NotNull Load load,
    @NotNull Duration hostGrace,
    @Valid @NotNull Sweep sweep,
    @NotNull Duration retryDelay,
    @Valid @NotNull HostChanged hostChanged,
    @Valid @NotNull Scheduling scheduling) {

  /**
   * @param playing 재생 중
   * @param idle 그 밖(준비중·멈춤·버퍼링·광고)
   * @param fast 방장 교체·재연결 직후
   * @param load 부하 단계의 하한
   * @param fastCount 교체 직후 간격을 쓰는 보고 수
   */
  public record Interval(
      @NotNull Duration playing,
      @NotNull Duration idle,
      @NotNull Duration fast,
      @NotNull Duration load,
      @Min(0) int fastCount) {

    /** 스크립트 인자 모양. */
    SyncOpArgs.Intervals toArgs() {
      return new SyncOpArgs.Intervals(
          playing.toMillis(), idle.toMillis(), fast.toMillis(), load.toMillis(), fastCount);
    }

    /** 칸이 없는 옛 hash의 간격 — 재생 상태별 기본값. */
    long defaultFor(String status) {
      return StoredSyncState.PLAYING.equals(status) ? playing.toMillis() : idle.toMillis();
    }
  }

  /**
   * @param recheck 초기화·방장 교체·침묵 처리 뒤 침묵 예약까지 — 방장 신호가 없는 방의 끝난 방 정리 주기를 겸한다
   */
  public record Silence(@NotNull Duration recheck) {}

  /**
   * @param enter 꺼짐에서 이 값 이상이면 켠다
   * @param exit 켜짐에서 이 값 이하이면 끈다
   */
  public record Load(@Min(0) long enter, @Min(0) long exit) {}

  /**
   * @param interval 앞 틱이 끝난 뒤 다음 틱까지(고정 지연)
   * @param batch 한 틱에 꺼내는 때가 된 원소 수
   */
  public record Sweep(@NotNull Duration interval, @Min(1) int batch) {}

  /**
   * @param queue 대기열 — 방장 교체·방 끝 사건이 함께 쓴다. 넘치면 버리고 WARN
   */
  public record HostChanged(@Min(1) int queue) {}

  /**
   * @param enabled 스윕 스케줄을 켤지 — 테스트는 끄고 {@code sweepOnce()}를 직접 부른다
   */
  public record Scheduling(boolean enabled) {}
}
