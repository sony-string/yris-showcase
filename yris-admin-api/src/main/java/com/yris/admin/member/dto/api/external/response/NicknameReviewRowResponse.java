package com.yris.admin.member.dto.api.external.response;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 닉네임 검토 목록 한 줄 — 키 14개가 전부다(화면이 strictObject 로 받는다). 확인 응답도 이 모양 하나다.
 *
 * <p>점수 넷과 기준값 셋은 DB {@code NUMERIC}을 그대로 JSON 숫자로 낸다. 반올림하지 않으므로 저장 자릿수가 그대로 보인다({@code
 * 0.4900}·{@code 0.700}).
 *
 * @param nickname 지금 닉네임({@code user_profiles.nickname})
 * @param nicknameCode 지금 코드 — 0 채움 6자리 문자열(회원 API 와 같다)
 * @param judgedNickname 점수가 매겨진 닉네임 — 어드민이 닉네임을 바꾼 뒤에는 {@code nickname}과 다르다
 * @param maxScore 세 점수 중 최댓값 — 기본 정렬 키
 * @param thresholds 판정 당시 질문별 기준값 셋 — 화면이 점수 칸마다 자기 질문의 기준값으로 색을 정한다
 * @param status {@code UNREVIEWED}·{@code REVIEWED}
 * @param reviewedAt 확인 시각 — 미확인이면 null
 * @param reviewedBy 확인한 어드민 계정 ID — 닉네임 변경 기록의 {@code actorName}과 같은 값. 미확인이면 null
 * @param reviewedVia {@code CONFIRM}·{@code NICKNAME_CHANGE} — 미확인이면 null
 */
public record NicknameReviewRowResponse(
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

  /** 판정 당시 질문별 기준값 — 키 순서는 부적절·정치·사칭이다. */
  public record Thresholds(
      BigDecimal inappropriate, BigDecimal political, BigDecimal impersonation) {}
}
