package com.yris.admin.nicknameai.dto.api.external.response;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 닉네임 AI 기준값 — 조회·변경이 같은 모양이다. 키 여섯이 전부다.
 *
 * @param defaultValue 설정되지 않은 칸에 core-api 가 쓰는 값({@code yris.admin.nickname-ai.default-threshold})
 * @param updatedAt 마지막 저장 시각 — 한 번도 저장하지 않았으면 null
 * @param updatedBy 마지막으로 저장한 어드민 계정 ID — 한 번도 저장하지 않았으면 null
 */
public record NicknameAiThresholdsResponse(
    Threshold inappropriate,
    Threshold political,
    Threshold impersonation,
    BigDecimal defaultValue,
    Instant updatedAt,
    String updatedBy) {

  /**
   * 질문 하나의 기준값.
   *
   * @param value 지금 적용되는 값 — 설정되지 않았으면 {@code defaultValue}와 같다
   * @param configured Redis 에 0~1 사이의 올바른 값이 있는가
   */
  public record Threshold(BigDecimal value, boolean configured) {}
}
