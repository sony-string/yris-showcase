package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_glossary} — 한 작품의 한국어 표기 등재 전체.
 *
 * <p><strong>대기 큐가 아니라 등재 전량이다.</strong> 검수가 필요 없는 행이 다수인 것이 정상이고, 사람이 볼 행인지는 {@link #needsReview}가
 * 답한다. 철회분도 빠지지 않으므로 «처리할 일»을 세려면 철회를 함께 걸러야 한다.
 *
 * <p><strong>유래·매칭 단계를 닫힌 열거로 받지 않는다.</strong> 어휘의 소유자는 파이프라인이고, 값이 하나 늘어나는 순간 어드민이 정상 데이터를 읽다가
 * 터진다. 사람이 읽는 문구로 옮기는 것은 화면 몫이다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다 — 엔티티 식별자에 작품
 * 이름공간이 들어 있어 좁힘 없이 전역으로 유일하다.
 */
@Entity
@Immutable
@Table(name = "v_glossary", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GlossaryView {

  /** 표기 교정·철회가 대상을 지목하는 키. 작품 이름공간이 포함돼 있어 전역으로 유일하다. */
  @Id
  @Column(name = "entity_id")
  private String entityId;

  @Column(name = "anime_id", nullable = false)
  private Long animeId;

  /** 원문에서 뽑힌 영어 원 표면 — 한국어 표기가 무엇을 옮긴 것인지 대조하는 축이다. */
  @Column(name = "surface_en", nullable = false)
  private String surfaceEn;

  /** 확정된 한국어 표기. {@code null}이면 표기를 확보하지 못한 것이고 임의 값으로 채우지 않는다. */
  @Column(name = "display_ko")
  private String displayKo;

  /** 인물 등재인지 비인물(용어) 등재인지. */
  @Column(name = "is_person", nullable = false)
  private boolean person;

  /** 표기의 유래. 열거로 다루지 않는다 — 계약이 값을 늘려도 목록이 서야 한다. */
  @Column(name = "provenance", nullable = false)
  private String provenance;

  /** 표기를 얻은 단계. 교정 패널이 «이 표기가 어디서 나왔나»를 보이는 재료다. */
  @Column(name = "match_stage", nullable = false)
  private String matchStage;

  /** 이 표면이 노출된 횟수 — 목록 정렬 키이자 교정 우선순위의 근거다. */
  @Column(name = "exposure_count", nullable = false)
  private int exposureCount;

  /** 처음 등장한 통산 회차. {@code null}이면 회차 기록에서 참조된 적이 없다는 뜻이다. */
  @Column(name = "first_appearance_ordinal")
  private Integer firstAppearanceOrdinal;

  /**
   * 이 행의 표기가 다른 정본 표기와 어긋날 때 관측된 수렴본. 비어 있으면 등재끼리의 모순이 없다.
   *
   * <p>이 값이 있는 행은 <strong>이 행의 표기를 고쳐도 검수 필요가 풀리지 않을 수 있다</strong> — 모순의 상대가 다른 등재다.
   */
  @Column(name = "canon_conflict")
  private String canonConflict;

  /**
   * 사람이 봐야 하는 행인가 — 자동 산출 표기이거나 정본 모순이 관측된 행이다.
   *
   * <p>판정식은 뷰가 소유한다. 서버가 같은 식을 다시 들면 두 벌이 갈리므로 원값을 그대로 나른다.
   */
  @Column(name = "needs_review", nullable = false)
  private boolean needsReview;

  /** 「이 표면은 등재하지 말라」는 어드민 판정이 걸려 있는지. 표기 교정(= 재등재)이 스탬프를 지우면 자동으로 풀린다. */
  @Column(name = "is_withdrawn", nullable = false)
  private boolean withdrawn;

  /** 철회를 처음 찍은 시각. 다시 철회해도 최초 시각이 유지된다. */
  @Column(name = "withdrawn_at")
  private Instant withdrawnAt;

  @Column(name = "withdrawn_by")
  private String withdrawnBy;

  @Column(name = "withdraw_reason")
  private String withdrawReason;

  /**
   * 표기 교정으로 밀려난 옛 표기 목록 — 빈 배열이면 교정 이력이 없다.
   *
   * <p>시간순으로 뒤에 쌓이므로 <strong>마지막 원소가 「직전까지 쓰이던 표기」</strong>다. 현 표기는 이 목록에 들어 있지 않다.
   */
  @Column(name = "superseded_display_ko", nullable = false)
  private String[] supersededDisplayKo;
}
