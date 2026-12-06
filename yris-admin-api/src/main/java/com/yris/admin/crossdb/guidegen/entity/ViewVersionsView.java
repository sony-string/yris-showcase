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
 * {@code contract.v_view_versions} — 한 뷰가 <strong>지나온 판</strong> 한 줄.
 *
 * <p>형제 표면들과 모수가 다르다. {@code v_review_queue}·{@code v_promotion_queue}는 활성 판 포인터를 통과해 뷰당 한 행을 싣지만 이
 * 표면은 판을 전부 싣는다 — 그래서 키가 다섯 값이고({@link ViewVersionsViewId}) «어느 판인가»를 묻는 조회만 이 뷰로 온다.
 *
 * <p>작품 게시(FDH-183)가 이 표면에 묻는 것은 둘이다:
 *
 * <ol>
 *   <li><strong>지금 무엇이 나가 있나</strong> — {@link #versionPublishedAt}이 가장 늦은 판. 활성 판 번호({@code
 *       v_review_queue.version})로 대신할 수 없다(ARCH-FDH-146 §6 D-2): 승인만 하고 아직 안 올린 새 판이 있으면 두 값이 갈리고,
 *       화면은 나가지도 않은 판 번호를 «현재 게시본»이라 말하게 된다.
 *   <li><strong>무엇이 달라지나</strong> — 그 게시된 판의 본문과 활성 판의 본문(FR-18 · US-6).
 * </ol>
 *
 * <p>블록 검수(FDH-167)의 판 이력 카드도 이 표면을 읽는다 — 본문 없이 판 행(번호·대표 여부·상태·적재 시각·게시 시각·사람 수정본 여부)을 세우고, 고른 판만
 * 본문까지 단건으로 읽는다. 되돌리기 흔적({@code rolled_back_at})은 어느 화면도 술어에 쓰지 않아 매핑하지 않는다 — 술어에 넣지 않기로 한 값을 들고
 * 있으면 나중에 누군가 «있으니까» 쓴다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다.
 */
@Entity
@Immutable
@Table(name = "v_view_versions", schema = "contract")
@IdClass(ViewVersionsViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ViewVersionsView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  @Id
  @Column(name = "boundary_n")
  private Integer boundaryN;

  @Id
  @Column(name = "lang")
  private String lang;

  @Id
  @Column(name = "block_type")
  private String blockType;

  /** 그 뷰 안에서 1부터 오르는 판 번호. 판마다 불변이다. */
  @Id
  @Column(name = "version")
  private Integer version;

  /**
   * 이 판이 <strong>지금 나가는 판</strong>인가 — 활성 포인터가 가리키는가.
   *
   * <p>대조 모달의 <em>오른쪽</em>을 고르는 데에만 쓴다. 「현재 게시본」 산식에는 넣지 않는다 — 그 질문의 축은 게시 시각이고, 두 축을 섞으면 되돌리기 직후에
   * 어느 쪽 답이 나올지가 실행 순서에 좌우된다.
   */
  @Column(name = "is_active", nullable = false)
  private boolean active;

  /** 그 판의 상태 — 닫힌 enum으로 받지 않는 이유는 {@link ReviewQueueView#getStatus()}와 같다. */
  @Column(name = "status", nullable = false)
  private String status;

  /**
   * <strong>이 판이</strong> 게시 상태로 마킹된 최초 시각 — {@code NULL}이면 한 번도 나간 적이 없다.
   *
   * <p>뷰 축의 {@code published_at}과 다른 값이다. 그쪽은 재물질화가 새 판으로 승계하는 «이 뷰의 게시본이 실재한다»이고, 이쪽은 승계되지 않는 판 축
   * 사실이다. 「현재 게시본」이 이 값 위에 서는 이유가 그것이다 — 승계되는 값으로 고르면 한 번도 안 나간 새 판이 «지금 나가는 판»으로 뽑힌다.
   */
  @Column(name = "version_published_at")
  private Instant versionPublishedAt;

  /**
   * 이 판이 적재된 시각 — 판 이력 목록이 «언제 만들어진 판인가»를 그리는 값이다.
   *
   * <p>{@code null}이면 판 축이 서기 전에 만들어져 시각을 모르는 판이다. 모르는 것을 마이그레이션 시각으로 채우지 않은 계약을 그대로 나른다.
   */
  @Column(name = "created_at")
  private Instant createdAt;

  /**
   * 이 판이 사람이 직접 고친 판인가 — 값 교정이 게시본을 덮어 만든 판이면 참이다.
   *
   * <p>정체 표시이지 위험 신호가 아니다. 판 이력에서 교정 전/후를 가르는 축이라, 되돌릴 판을 고를 때 본문을 눈으로 대조하지 않아도 된다. 승계되지 않는 판 축 값이라
   * 다음 산출이 얹히면 그 새 판에서는 거짓이다.
   */
  @Column(name = "admin_edited", nullable = false)
  private boolean adminEdited;

  /**
   * 그 판의 본문 전문 — 대조 모달이 좌우에 그리는 값이다.
   *
   * <p>{@code jsonb}를 문자열로 받는 이유는 {@link PromotionQueueView#getPayload()}와 같다. 이쪽은 복사가 아니라 표시용이지만
   * 자바 타입으로 역직렬화하지 않는 이유는 같다 — 미지 필드가 사라지면 «달라진 곳»이 실제와 다르게 보인다.
   */
  @Column(name = "payload", nullable = false)
  private String payload;
}
