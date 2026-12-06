package com.yris.core.users.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 닉네임 거절 시도 한도의 기본값 — 어드민이 Redis 설정 해시({@value NicknameAttemptLimitSettings#KEY})에 값을 적지 않았거나 칸이
 * 깨졌고, 이 인스턴스가 읽은 마지막 값도 없을 때만 쓴다(ARCH-FDH-327 LD-5).
 *
 * <p>범위는 어드민 서버의 저장 검증과 같다. 밖이면 기동에서 깨뜨린다 — 물러설 값이 어드민 화면에서 적을 수 없는 값이면 화면과 판정이 갈린다.
 *
 * @param maxRejections 시간 창 안에서 받는 거절 횟수 — 이 값에 닿으면 429다. 1~100, 기본 10. admin-api {@code
 *     yris.admin.nickname-ai.attempt-limit.default-max-rejections}와 함께 바꾼다
 * @param windowMinutes 시간 창(분) — 첫 거절부터 이 시간이 지나면 횟수가 사라진다. 1~1440, 기본 60. admin-api {@code
 *     yris.admin.nickname-ai.attempt-limit.default-window-minutes}와 함께 바꾼다
 */
@ConfigurationProperties(prefix = "yris.users.nickname-ai.attempt-limit")
public record NicknameAttemptLimitProperties(Integer maxRejections, Integer windowMinutes) {

  static final int DEFAULT_MAX_REJECTIONS = 0; // [비공개] 운영 값은 공개 저장소에서 제외
  static final int DEFAULT_WINDOW_MINUTES = 0; // [비공개] 운영 값은 공개 저장소에서 제외

  /** 설정이 비어도 부팅은 되어야 한다 — 빈 칸은 기본값으로 채우고, 범위 밖이면 깨뜨린다. */
  public NicknameAttemptLimitProperties {
    maxRejections = maxRejections == null ? DEFAULT_MAX_REJECTIONS : maxRejections;
    windowMinutes = windowMinutes == null ? DEFAULT_WINDOW_MINUTES : windowMinutes;
    if (!NicknameAttemptLimitSettings.validMaxRejections(maxRejections)) {
      throw new IllegalArgumentException(
          "yris.users.nickname-ai.attempt-limit.max-rejections는 %d~%d여야 합니다: %d"
              .formatted(
                  NicknameAttemptLimitSettings.MIN_MAX_REJECTIONS,
                  NicknameAttemptLimitSettings.MAX_MAX_REJECTIONS,
                  maxRejections));
    }
    if (!NicknameAttemptLimitSettings.validWindowMinutes(windowMinutes)) {
      throw new IllegalArgumentException(
          "yris.users.nickname-ai.attempt-limit.window-minutes는 %d~%d여야 합니다: %d"
              .formatted(
                  NicknameAttemptLimitSettings.MIN_WINDOW_MINUTES,
                  NicknameAttemptLimitSettings.MAX_WINDOW_MINUTES,
                  windowMinutes));
    }
  }

  /** 빈 설정 — 단위 테스트가 기본값 묶음을 직접 만들 때 쓴다. */
  static NicknameAttemptLimitProperties defaults() {
    return new NicknameAttemptLimitProperties(null, null);
  }
}
