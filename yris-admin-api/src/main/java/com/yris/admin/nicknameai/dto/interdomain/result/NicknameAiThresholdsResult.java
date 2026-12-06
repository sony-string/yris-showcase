package com.yris.admin.nicknameai.dto.interdomain.result;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 닉네임 AI 기준값의 지금 상태 — 조회·변경 공통.
 *
 * @param defaultValue 설정되지 않은 칸에 적용되는 값
 * @param updatedAt 마지막 저장 시각 — 없거나 읽을 수 없으면 null
 * @param updatedBy 마지막으로 저장한 어드민 — 없으면 null
 */
public record NicknameAiThresholdsResult(
    Threshold inappropriate,
    Threshold political,
    Threshold impersonation,
    BigDecimal defaultValue,
    Instant updatedAt,
    String updatedBy) {

  /**
   * 질문 하나.
   *
   * @param value 적용되는 값 — 설정되지 않았으면 기본값
   * @param configured Redis 에 올바른 값이 있는가
   */
  public record Threshold(BigDecimal value, boolean configured) {}
}
