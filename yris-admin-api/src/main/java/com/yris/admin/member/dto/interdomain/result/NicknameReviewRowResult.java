package com.yris.admin.member.dto.interdomain.result;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 닉네임 검토 한 줄 — 목록 항목과 확인 결과가 같은 모양이다.
 *
 * <p>상태·경로는 문자열로 나른다. core 엔티티의 열거형은 entity 레이어라 이 계약에서 쓸 수 없다(ArchUnit 룰 1). {@link #toString()}에
 * 두 닉네임 값을 넣지 않는다(LD-7).
 *
 * @param uid 회원 식별번호의 소문자 정식 표기
 * @param nickname 지금 닉네임
 * @param nicknameCode 0 채움 6자리
 * @param judgedNickname 점수가 매겨진 닉네임
 * @param thresholds 판정 당시 질문별 기준값 셋
 * @param status {@code UNREVIEWED}·{@code REVIEWED}
 * @param reviewedVia {@code CONFIRM}·{@code NICKNAME_CHANGE}. 미확인이면 null
 */
public record NicknameReviewRowResult(
    String uid,
    String nickname,
    String nicknameCode,
    String judgedNickname,
    BigDecimal inappropriate,
    BigDecimal political,
    BigDecimal impersonation,
    BigDecimal maxScore,
    Thresholds thresholds,
    Instant judgedAt,
    String status,
    Instant reviewedAt,
    String reviewedBy,
    String reviewedVia) {

  @Override
  public String toString() {
    return "NicknameReviewRowResult[maxScore=%s, status=%s, reviewedVia=%s]"
        .formatted(maxScore, status, reviewedVia);
  }

  /** 판정 당시 질문별 기준값 — 부적절·정치·사칭. */
  public record Thresholds(
      BigDecimal inappropriate, BigDecimal political, BigDecimal impersonation) {}
}
