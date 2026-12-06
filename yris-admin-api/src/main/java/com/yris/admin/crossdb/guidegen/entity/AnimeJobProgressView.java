package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_anime_job_progress} — 작품별 가이드 생성 잡 이력.
 *
 * <p><strong>이 스토리가 이 뷰에 묻는 것은 하나다: 행이 있는가.</strong> 뷰가 {@code pipeline_job}을 작품별로 묶어 만들어지므로 잡을 한
 * 번도 돌리지 않은 작품은 <strong>행 자체가 없다</strong> — 즉 행의 존재가 곧 «이력 있음»이고, 그것이 삭제 차단 조건이다(PRD FR-7 · ARCH §6
 * D-7).
 *
 * <p>{@code job_count}를 함께 드는 것은 판정 때문이 아니라 <strong>차단 사유를 말할 수 있게</strong> 하기 위해서다. 나머지 진행 축(요청 구간
 * 합성·최신 잡·증분 시작)은 발주·개요 화면의 재료라 이 스토리가 매핑하지 않는다.
 *
 * <p>{@code @Immutable}·{@code @Id} 가정에 대한 설명은 {@link OnboardingRegistrationView}에 있다 — 같은 규율이 같은
 * 이유로 적용된다.
 */
@Entity
@Immutable
@Table(name = "v_anime_job_progress", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnimeJobProgressView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  @Column(name = "job_count", nullable = false)
  private int jobCount;

  /**
   * 지금 큐에 있거나 도는 중인 잡 수 — 0이 아니면 <strong>활성 잡 보유</strong>다.
   *
   * <p>발주는 작품당 활성 잡 1을 넘길 수 없고, 그 최종 권위는 파이프라인의 부분 유니크 제약이다. 어드민이 이 값으로 거절하는 것은 사용자에게 사유를 말해 주기 위한
   * 선차단이며, 검증 통과 직후의 경합은 방어하지 않는다.
   */
  @Column(name = "active_job_count", nullable = false)
  private int activeJobCount;

  /** 요청 구간들의 시작 최솟값 — 등록값이 아니라 <strong>요청 이력의 합성</strong>이다. 구간을 말하지 않는 잡은 여기 끼지 않는다. */
  @Column(name = "requested_start_min")
  private Integer requestedStartMin;

  /** 요청 구간들의 끝 최댓값. 시작 최솟값과 짝으로 「누적 요청 n–m화」를 이룬다. */
  @Column(name = "requested_end_max")
  private Integer requestedEndMax;

  /**
   * 진행 회차 총합 — 성공한 잡이 실제 처리한 구간 끝의 최댓값이고, 비어 있으면 성공 이력이 없다는 뜻이다.
   *
   * <p>증분 발주의 시작 상한이 이 값 + 1이다. 비어 있을 때 화면이나 서버가 1 같은 기본값을 지어내면 파이프라인이 거부할 발주가 성립하므로, «없음»을 그대로
   * 나른다.
   */
  @Column(name = "progressed_through")
  private Integer progressedThrough;
}
