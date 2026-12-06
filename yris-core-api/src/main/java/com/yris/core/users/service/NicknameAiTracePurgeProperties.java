package com.yris.core.users.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 탈퇴 회원의 Langfuse 기록 삭제 잡({@link NicknameAiTracePurgeJob}) 설정.
 *
 * <p>잡의 시각({@code cron})은 {@code @Scheduled}가 설정에서 바로 읽으므로 여기 두지 않는다({@code
 * yris.users.nickname-ai.trace-purge.cron}, 기본 매일 05:00 KST).
 *
 * @param maxBatches 한 회차에 보내는 삭제 요청 수의 상한 — 한 요청이 기록 ID 50개다. 1 이상, 기본 5. 잡의 중복 실행을 막지 않으므로
 *     「core-api 최대 대수 × 이 값 ≤ Langfuse 하루 삭제 한도」를 지키는 값이어야 한다(4대 × 5 = 20 ≤ 50, ARCH-FDH-327 §5)
 */
@ConfigurationProperties(prefix = "yris.users.nickname-ai.trace-purge")
public record NicknameAiTracePurgeProperties(Integer maxBatches) {

  static final int DEFAULT_MAX_BATCHES = 5;

  /** 설정이 비어도 부팅은 되어야 한다 — 빈 칸은 기본값으로 채우고, 1 미만이면 깨뜨린다. */
  public NicknameAiTracePurgeProperties {
    maxBatches = maxBatches == null ? DEFAULT_MAX_BATCHES : maxBatches;
    if (maxBatches < 1) {
      throw new IllegalArgumentException(
          "yris.users.nickname-ai.trace-purge.max-batches는 1 이상이어야 합니다: " + maxBatches);
    }
  }
}
