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
 * {@code contract.v_promotion_queue} — 지금 <strong>올려도 되는</strong> 뷰 한 줄.
 *
 * <p><strong>이 표면의 술어가 게시 자격을 대신 판정한다</strong>(ARCH-FDH-146 §4.1). 격리·억제·철회·지나간 판이 전부 뷰 안쪽 조건이라,
 * 어드민이 그 규칙을 다시 구현하지 않는다 — 다시 구현하면 두 벌이 되고, 갈리는 순간 나가면 안 되는 뷰가 나간다. 여기 실린 행은 그대로 올리면 되는 행이다.
 *
 * <p>{@link #payload}가 이 뷰를 쓰는 이유 전부다. 게시 실행은 이 값을 <strong>한 글자도 건드리지 않고</strong> 게시본 저장소에
 * 복사한다({@code constraints.md} C-1 · NFR-4) — 변환·검증·필터 코드를 두지 않는 것이 계약이고, 400KB 한도·격리 판정은 생산
 * 시점(FDH-93) 몫이다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다.
 */
@Entity
@Immutable
@Table(name = "v_promotion_queue", schema = "contract")
@IdClass(PromotionQueueViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PromotionQueueView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /** 스포일러 경계 회차 — 게시본 키의 {@code N}이 되는 값이다. */
  @Id
  @Column(name = "boundary_n")
  private Integer boundaryN;

  /**
   * 뷰 언어.
   *
   * <p>게시 실행은 언어를 가르지 않는다(SD-3) — 한 경계를 올리면 그 경계의 {@code ko}·{@code en}이 함께 나간다. 화면의 언어 선택은 표를 보는
   * 축일 뿐 실행의 축이 아니다.
   */
  @Id
  @Column(name = "lang")
  private String lang;

  @Id
  @Column(name = "block_type")
  private String blockType;

  /**
   * 게시본 본문 전문 — <strong>무변환 복사 대상</strong>이다.
   *
   * <p>{@code jsonb}를 문자열로 받는다. 이 엔티티가 읽기 전용이라 쓰기 바인딩이 없고, PostgreSQL 드라이버가 {@code jsonb} 컬럼의
   * {@code getString}에 JSON 본문을 그대로 돌려주기 때문이다. 자바 타입으로 역직렬화하지 않는 것이 핵심이다 — 매핑 계층을 끼우는 순간 미지 필드가 조용히
   * 사라지고, 그것이 정확히 C-1이 막는 사고다.
   */
  @Column(name = "payload", nullable = false)
  private String payload;

  /**
   * 승인 시각 — 뷰의 술어가 이미 «비어 있지 않음»을 걸었다.
   *
   * <p>업로드 순서를 이 값으로 정하지 않는다. 한 실행이 그 경계의 대기 전량을 올리므로 순서가 결과를 바꾸지 않고, 정렬 축을 두면 «어느 순서로 올렸나»가 계약이 되어
   * 버린다.
   */
  @Column(name = "approved_at", nullable = false)
  private Instant approvedAt;
}
