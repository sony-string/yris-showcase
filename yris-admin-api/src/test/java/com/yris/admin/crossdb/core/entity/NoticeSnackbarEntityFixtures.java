package com.yris.admin.crossdb.core.entity;

import java.time.Instant;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 공지 스낵바 한 행을 코드로 세운다 — 행은 core-api 마이그레이션이 심고 이 서버에는 만드는 프로덕션 경로가 없다.
 *
 * <p>엔티티 패키지에 두는 것은 보호 생성자에 닿기 위해서다.
 */
public final class NoticeSnackbarEntityFixtures {

  private NoticeSnackbarEntityFixtures() {}

  public static NoticeSnackbarConfig config(
      boolean enabled, String message, String url, Instant contentUpdatedAt, Instant updatedAt) {
    NoticeSnackbarConfig config = new NoticeSnackbarConfig();
    ReflectionTestUtils.setField(config, "id", NoticeSnackbarConfig.ROW_ID);
    ReflectionTestUtils.setField(config, "enabled", enabled);
    ReflectionTestUtils.setField(config, "message", message);
    ReflectionTestUtils.setField(config, "url", url);
    ReflectionTestUtils.setField(config, "contentUpdatedAt", contentUpdatedAt);
    ReflectionTestUtils.setField(config, "updatedAt", updatedAt);
    return config;
  }

  /** 마이그레이션이 심은 첫 행 — 꺼짐·빈 문구·빈 주소. */
  public static NoticeSnackbarConfig seeded(Instant at) {
    return config(false, "", "", at, at);
  }
}
