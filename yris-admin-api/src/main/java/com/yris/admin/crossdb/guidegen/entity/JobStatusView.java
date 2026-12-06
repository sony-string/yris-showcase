package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_job_status} — 생성 잡 하나의 실행 상태를 담은 한 줄.
 *
 * <p>모수는 그 작품의 잡 전량이다 — 대기·실행 중·성공·실패·취소가 모두 실리므로 대기 큐가 아니다. 실행 이력 카드가 이 표면 하나로 서고, 잡 취소도 여기서 «지금
 * 어떤 상태인가»와 «취소 요청이 이미 접수됐는가»를 읽는다. 그 두 값이 서로 다른 축이라는 것과 구간이 값·표식 한 쌍이라는 것이 이 표면을 읽는 규율인데, 근거는 각
 * 필드에 적었다.
 *
 * <p><strong>컬럼을 전부 매핑하지 않는다.</strong> 진행 단계 이름·시작 끝 시각·발주 시점 어댑터 스냅샷은 이 화면이 그리지 않는 값이라 매핑하지 않는다 —
 * 안 쓰는 컬럼을 미리 들면 그 계약이 바뀔 때 이 슬라이스가 함께 깨진다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다 — 같은 이유로 같은 규율이
 * 적용된다. 이 뷰는 잡 한 건이 곧 한 행이라 식별자가 좁힘 없이 유일하다.
 */
@Entity
@Immutable
@Table(name = "v_job_status", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class JobStatusView {

  @Id
  @Column(name = "job_id")
  private UUID jobId;

  @Column(name = "anime_id", nullable = false)
  private Long animeId;

  /**
   * 잡 종류 — 계약이 정한 값이 문자열로 온다.
   *
   * <p>닫힌 열거로 역직렬화하지 않는다. 어휘의 소유자는 파이프라인이고, 값이 하나 늘어나는 순간 어드민이 <strong>정상 데이터를 읽다가 터지는</strong> 쪽으로
   * 실패한다 — 표시 매핑은 화면 몫이다.
   */
  @Column(name = "job_type", nullable = false)
  private String jobType;

  /**
   * 9단계 전부의 상태를 담은 사전의 <strong>원문</strong>.
   *
   * <p>컬럼 타입이 {@code jsonb}인데 필드를 평범한 {@code String}으로 둔다 — 읽기 전용이라 그것으로 충분하고, 드라이버가 {@code jsonb}를
   * 문자열로 그대로 돌려준다. 단계 이름은 파이프라인 어휘라 이 층에서도 응답에서도 손대지 않는다: 어드민이 아는 단계만 통과시키면 계약이 단계를 늘렸을 때 그 값이 조용히
   * 사라진다. 단계별 수치의 이름만 응답 조립에서 API 표기로 옮긴다.
   */
  @Column(name = "stage_states", nullable = false)
  private String stageStates;

  /** 잡의 종단 상태 — 이 값만이 성패를 말한다. 어휘 소유자는 파이프라인이라 문자열로 나른다. */
  @Column(name = "status", nullable = false)
  private String status;

  /** 실패·거부로 끝난 이유(마스킹된 요약). 비어 있으면 사유가 기록되지 않은 잡이다. */
  @Column(name = "failure_reason")
  private String failureReason;

  /**
   * 취소 요청이 접수된 시각. 비어 있으면 요청이 없다.
   *
   * <p><strong>취소 요청은 상태가 아니다.</strong> 이 값이 찍혀도 상태는 여전히 실행 중일 수 있다 — 러너가 단위 경계에서 그 요청을 읽고 스스로 멈춘
   * 뒤에야 상태가 취소로 바뀐다. 화면이 «요청함»과 «멈춤»을 가르려면 두 값을 함께 읽어야 한다.
   */
  @Column(name = "cancel_requested_at")
  private Instant cancelRequestedAt;

  /** 취소를 요청한 어드민 이름. 접수 시각과 항상 함께 서거나 함께 빈다. */
  @Column(name = "cancel_requested_by")
  private String cancelRequestedBy;

  @Column(name = "requested_start")
  private Integer requestedStart;

  @Column(name = "requested_end")
  private Integer requestedEnd;

  /**
   * 신규 회차가 0인 잡이라는 표식 — <strong>구간은 값과 표식이 한 쌍이다</strong>.
   *
   * <p>참이면 구간을 말하지 않는 잡(명령 소화 전용)이라, 구간이 비어 있는 것(미지정·미종료)과 뜻이 다르다. 둘을 뭉뚱그리면 진행 총합과 누적 요청 합성이 조용히
   * 틀어진다.
   */
  @Column(name = "requested_is_empty", nullable = false)
  private boolean requestedIsEmpty;

  @Column(name = "effective_start")
  private Integer effectiveStart;

  @Column(name = "effective_end")
  private Integer effectiveEnd;

  /** 실제로 처리한 신규 회차도 0이었다는 표식. 아직 끝나지 않은 잡은 비어 있어 «모른다»가 표현된다. */
  @Column(name = "effective_is_empty")
  private Boolean effectiveIsEmpty;

  /** 실행 관측 도구의 트레이스 식별자. 비어 있으면 이 잡에는 열어 볼 트레이스가 없다. */
  @Column(name = "trace_id")
  private String traceId;

  /** 발주(수립) 시각 — 실행 이력을 시간 역순으로 세우는 축이다. */
  @Column(name = "queued_at", nullable = false)
  private Instant queuedAt;
}
