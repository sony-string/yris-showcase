package com.yris.admin.nicknameai.dto.interdomain.result;

import java.time.Instant;

/**
 * 닉네임 거절 시도 한도의 지금 상태 — 조회·변경 공통.
 *
 * @param defaultValue 설정되지 않은 칸에 적용되는 값
 * @param updatedAt 마지막 저장 시각 — 없거나 읽을 수 없으면 null
 * @param updatedBy 마지막으로 저장한 어드민 — 없으면 null
 */
public record NicknameAiAttemptLimitResult(
    Setting maxRejections,
    Setting windowMinutes,
    DefaultValue defaultValue,
    Instant updatedAt,
    String updatedBy) {

  /**
   * 칸 하나.
   *
   * @param value 적용되는 값 — 설정되지 않았으면 기본값
   * @param configured Redis 에 올바른 값이 있는가
   */
  public record Setting(int value, boolean configured) {}

  /** 두 칸의 기본값. */
  public record DefaultValue(int maxRejections, int windowMinutes) {}
}
