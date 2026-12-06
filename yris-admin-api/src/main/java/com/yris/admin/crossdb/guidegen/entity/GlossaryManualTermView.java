package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_glossary_manual_term} — 비인물 용어를 사람이 직접 등재한 수기 사전의 현황.
 *
 * <p><strong>교정이 곧 같은 표면 재등재다.</strong> 지금 무슨 표기가 올라가 있는지 이 표면에서 보지 않으면 어드민은 무엇을 덮어쓰는지 모른 채 값을 넣게
 * 된다. 철회분도 실리므로 행 수는 파이프라인이 실제로 쓰는 유효 등재 수보다 많을 수 있다.
 *
 * <p>키가 복합인 것은 유일성 축이 (작품, 정규화 표면)이기 때문이다({@link GlossaryManualTermViewId}). 단일 키를 가정하면 1차 캐시가 서로
 * 다른 작품의 같은 표면을 한 행으로 접는다.
 *
 * <p>{@code @Immutable} 규율의 근거는 {@link OnboardingRegistrationView}에 있다.
 */
@Entity
@Immutable
@Table(name = "v_glossary_manual_term", schema = "contract")
@IdClass(GlossaryManualTermViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GlossaryManualTermView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /** 정규화 표면 — 유일성 축이다. 같은 키면 같은 행이라 새 행이 생기지 않는다. */
  @Id
  @Column(name = "surface_key")
  private String surfaceKey;

  /** 등재할 때 입력한 원 표면 그대로의 값. 재등재·철회를 부를 때 넘기는 인자다. */
  @Column(name = "surface_en", nullable = false)
  private String surfaceEn;

  /** 사람이 확정한 한국어 표기. 재수집이나 자동 산출이 덮어쓰지 않는다. */
  @Column(name = "display_ko", nullable = false)
  private String displayKo;

  /** 등재하거나 교정한 어드민 이름. 최신 등록자 한 명만 남는다. */
  @Column(name = "actor_name")
  private String actorName;

  /** 최초 등재 시각. 재등재로 갱신되지 않는다. */
  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  /** 마지막 등재·교정 시각 — 목록을 세우는 축이다. 같은 표면을 다시 올리면 이 값이 갱신된다. */
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  /** 철회 상태인지. 재등재가 스탬프를 지우면 자동으로 풀린다 — 복원 표면이 따로 없다. */
  @Column(name = "is_withdrawn", nullable = false)
  private boolean withdrawn;

  @Column(name = "withdrawn_at")
  private Instant withdrawnAt;

  @Column(name = "withdrawn_by")
  private String withdrawnBy;

  @Column(name = "withdraw_reason")
  private String withdrawReason;
}
