package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_core.nickname_ai_review} — 회원의 지금 닉네임에 대한 AI 판정 점수와 어드민 검토 상태. 한 회원 한 행이고 이력이 아니다.
 * 스키마 소유자는 core-api 다({@code V27__create_nickname_ai_review.sql}).
 *
 * <p>행을 넣고 점수를 덮어쓰고 지우는 것은 core-api 다(회원 본인 저장 때). 어드민은 <strong>검토 칸 넷({@code status}·{@code
 * reviewed_*})만</strong> 바꾼다 — 그래서 점수·기준값·닉네임·판정 시각은 {@code updatable = false}로 막아 둔다. 쓰기는 {@code
 * NicknameAiReviewRepository}의 조건부 UPDATE 두 문장뿐이고 공개 setter 는 없다({@link UserProfile} 선례 — 같은 이유로
 * {@code @Immutable}을 달지 않는다. 불변 엔티티는 일괄 UPDATE 를 막는다).
 *
 * <p>{@code max_score}는 생성 칼럼이다({@code GREATEST(…)} STORED). 읽기만 하고 넣지도 바꾸지도 않는다 — 넣으려 들면
 * PostgreSQL 이 거절한다.
 *
 * <p>점수는 {@code NUMERIC}을 {@link BigDecimal} 그대로 든다. {@code double}로 읽으면 저장값과 다른 수가 응답에 나갈 수 있어,
 * 「반올림하지 않는다」는 계약을 타입이 지킨다.
 *
 * <p>운영 전제: 어드민 DB 계정({@code admin_api})에 이 표 {@code SELECT}·{@code UPDATE} 권한이 있어야 한다. core V27 이
 * 역할이 있을 때만 GRANT 하므로(SD-21) 배포 전에 {@code has_table_privilege('admin_api', 'nickname_ai_review',
 * …)}로 둘 다 참인지 확인한다. 없으면 목록·확인뿐 아니라 어드민 닉네임 변경까지 503 이 된다.
 */
@Entity
@Table(name = "nickname_ai_review")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NicknameAiReview {

  /** {@code user_profiles.id} — 한 회원 한 행이라 기본 키가 곧 프로필 참조다. */
  @Id
  @Column(name = "user_profile_id")
  private Long userProfileId;

  /** 점수가 매겨진 닉네임. 어드민이 닉네임을 바꾼 뒤에는 지금 닉네임과 다를 수 있다. */
  @Column(name = "nickname", nullable = false, updatable = false)
  private String nickname;

  @Column(name = "inappropriate", nullable = false, updatable = false)
  private BigDecimal inappropriate;

  @Column(name = "political", nullable = false, updatable = false)
  private BigDecimal political;

  @Column(name = "impersonation", nullable = false, updatable = false)
  private BigDecimal impersonation;

  /** 세 점수 중 최댓값 — 생성 칼럼. 목록의 정렬 키다. */
  @Column(name = "max_score", insertable = false, updatable = false)
  private BigDecimal maxScore;

  /**
   * 판정 당시 질문별 기준값 셋(부적절·정치·사칭) — 기준값을 바꾼 뒤에도 그때 질문마다 몇에 통과했는지 남는다(ARCH-FDH-327 LD-4). {@code
   * NUMERIC(4, 3)}을 그대로 든다({@code 0.700}).
   */
  @Column(name = "inappropriate_threshold", nullable = false, updatable = false)
  private BigDecimal inappropriateThreshold;

  @Column(name = "political_threshold", nullable = false, updatable = false)
  private BigDecimal politicalThreshold;

  @Column(name = "impersonation_threshold", nullable = false, updatable = false)
  private BigDecimal impersonationThreshold;

  @Column(name = "judged_at", nullable = false, updatable = false)
  private Instant judgedAt;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false)
  private NicknameReviewStatus status;

  @Column(name = "reviewed_at")
  private Instant reviewedAt;

  /** 확인한 어드민 — 세션 계정 ID. 닉네임 변경 기록의 {@code actor_name}과 같은 값이다. */
  @Column(name = "reviewed_by")
  private String reviewedBy;

  @Enumerated(EnumType.STRING)
  @Column(name = "reviewed_via")
  private NicknameReviewVia reviewedVia;

  public boolean isReviewed() {
    return status == NicknameReviewStatus.REVIEWED;
  }
}
