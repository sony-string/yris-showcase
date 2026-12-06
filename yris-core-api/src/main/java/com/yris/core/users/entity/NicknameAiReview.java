package com.yris.core.users.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 회원의 지금 닉네임에 대한 AI 판정 점수와 어드민 검토 상태 — 한 회원 한 행이다({@code V27}). 어드민 「닉네임 검토」 목록의 원천이다.
 *
 * <p><b>이 엔티티로는 쓰지 않는다.</b> core-api의 쓰기는 리포지토리의 네이티브 upsert와 벌크 삭제 둘뿐이다({@link
 * com.yris.core.users.repository.NicknameAiReviewRepository}). 이 클래스는 테이블 형태의 자바 측 선언이자 Spring Data
 * 리포지토리의 앵커다. 칸의 뜻은 V27 머리 주석이 정본이다.
 *
 * <p>프로필을 연관이 아니라 스칼라 번호({@code userProfileId})로 든다. core-api에는 이 행을 읽어 프로필로 건너가는 경로가 없고, 쓰기는 잠근
 * 프로필의 번호만 있으면 된다.
 *
 * <p>검토 칸 셋({@code reviewed_*})은 어드민 서버가 채운다. core-api는 닉네임이 바뀌어 점수를 새로 쓸 때 셋을 비우기만 한다. {@code
 * max_score}는 생성 칼럼이라 읽기 전용으로 매핑한다.
 */
@Entity
@Table(name = "nickname_ai_review")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NicknameAiReview {

  /** 점수 칸의 소수 자릿수 — {@code NUMERIC(5, 4)}. */
  static final int SCORE_SCALE = 4;

  /**
   * 기준값 칸의 소수 자릿수 — {@code NUMERIC(4, 3)}. 판정이 쓰는 기준값은 소수 둘째 자리까지라(설정 검증과 Redis 칸 읽기가 그보다 잘게 적힌 값을
   * 막는다, {@code NicknameAiThresholds}) 이 칸에 반올림 없이 들어간다 — 판정 당시 기준값을 반올림해 남기면 「그때 몇에 통과했는지」가 틀린 기록이
   * 된다.
   */
  public static final int THRESHOLD_SCALE = 3;

  @Id private Long userProfileId;

  @Column(nullable = false, length = 50)
  private String nickname;

  @Column(nullable = false, precision = 5, scale = 4)
  private BigDecimal inappropriate;

  @Column(nullable = false, precision = 5, scale = 4)
  private BigDecimal political;

  @Column(nullable = false, precision = 5, scale = 4)
  private BigDecimal impersonation;

  /** 세 점수 중 최댓값 — DB 생성 칼럼이라 쓰지 않는다. */
  @Column(insertable = false, updatable = false, precision = 5, scale = 4)
  private BigDecimal maxScore;

  /** 판정 당시 질문별 기준값 셋 — 어드민 검토 화면이 점수 칸마다 자기 질문의 기준값으로 색을 정한다(ARCH-FDH-327 LD-4). */
  @Column(nullable = false, precision = 4, scale = 3)
  private BigDecimal inappropriateThreshold;

  @Column(nullable = false, precision = 4, scale = 3)
  private BigDecimal politicalThreshold;

  @Column(nullable = false, precision = 4, scale = 3)
  private BigDecimal impersonationThreshold;

  @Column(nullable = false)
  private Instant judgedAt;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Status status;

  private Instant reviewedAt;

  @Column(length = 100)
  private String reviewedBy;

  @Enumerated(EnumType.STRING)
  @Column(length = 16)
  private ReviewedVia reviewedVia;

  /**
   * 판정 확률을 점수 칸의 값으로 — 소수 넷째 자리 아래를 <b>버린다</b>.
   *
   * <p>반올림하지 않는 것은 「저장된 점수는 셋 다 기준값 미만」(V27 머리 주석)을 지키기 위해서다. 기준값 0.7에서 확률 0.69996으로 통과한 이름을 반올림하면
   * 0.7000이 되어 기준값과 같아진다 — 검토 화면에서 통과한 이름이 기준값에 걸린 것처럼 보인다. 기준값은 소수 둘째 자리까지라(칸은 {@link
   * #THRESHOLD_SCALE}자리) 버린 값은 언제나 기준값보다 작다.
   */
  public static BigDecimal scoreOf(double probability) {
    return BigDecimal.valueOf(probability).setScale(SCORE_SCALE, RoundingMode.DOWN);
  }

  /**
   * 기준값을 기준값 칸의 값으로 — 자릿수만 맞춘다. 더 잘게 적힌 값은 설정 검증(기동)과 기준값 읽기(Redis 값)가 막으므로 여기서 반올림할 일이 없다.
   *
   * @throws ArithmeticException 소수 셋째 자리 아래에 값이 있을 때
   */
  public static BigDecimal thresholdOf(double threshold) {
    return BigDecimal.valueOf(threshold).setScale(THRESHOLD_SCALE, RoundingMode.UNNECESSARY);
  }

  /** 검토 상태 — 닉네임이 바뀌어 점수를 새로 쓰면 언제나 {@link #UNREVIEWED}로 돌아간다. */
  public enum Status {
    UNREVIEWED,
    REVIEWED
  }

  /** 확인된 경로 — 어드민 서버만 쓴다. */
  public enum ReviewedVia {
    /** 어드민이 「문제없음 확인」을 눌렀다. */
    CONFIRM,
    /** 어드민이 닉네임을 바꿨다 — 점수는 옛 닉네임의 것이라 {@code nickname} 칸에 남는다. */
    NICKNAME_CHANGE
  }
}
