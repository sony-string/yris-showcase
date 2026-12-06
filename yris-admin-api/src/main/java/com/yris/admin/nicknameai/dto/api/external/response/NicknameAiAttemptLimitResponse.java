package com.yris.admin.nicknameai.dto.api.external.response;

import java.time.Instant;

/**
 * 닉네임 거절 시도 한도 — 조회·변경이 같은 모양이다. 키 다섯이 전부다.
 *
 * @param defaultValue 설정되지 않은 칸에 core-api 가 쓰는 값({@code
 *     yris.admin.nickname-ai.attempt-limit.default-*})
 * @param updatedAt 마지막 저장 시각 — 한 번도 저장하지 않았으면 null
 * @param updatedBy 마지막으로 저장한 어드민 계정 ID — 한 번도 저장하지 않았으면 null
 */
public record NicknameAiAttemptLimitResponse(
    Setting maxRejections,
    Setting windowMinutes,
    DefaultValue defaultValue,
    Instant updatedAt,
    String updatedBy) {

  /**
   * 칸 하나.
   *
   * @param value 지금 적용되는 값(JSON 정수) — 설정되지 않았으면 {@code defaultValue}의 같은 칸과 같다
   * @param configured Redis 에 범위 안의 올바른 정수가 있는가
   */
  public record Setting(int value, boolean configured) {}

  /** 두 칸의 기본값. */
  public record DefaultValue(int maxRejections, int windowMinutes) {}
}
