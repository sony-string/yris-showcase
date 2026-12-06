package com.yris.core.auth.dto.api.internal.response;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 첫 RT 응답의 문자열 표현 — SPEC-FDH-336-core-be NFR-1(기록에 토큰 값 0건)의 단위 분이다.
 *
 * <p>응답 본문은 접근자로 직렬화되므로 칸은 그대로 나간다(케이스 1·4). 여기서는 {@code toString}만 가린다는 것을 본다.
 */
class SystemAccountRefreshTokenInternalResponseTest {

  private static final String REFRESH_TOKEN = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIwMTk5YTRlNyJ9.sig";

  private static final Instant EXPIRES_AT = Instant.parse("2026-11-06T03:00:00Z");

  @Test
  @DisplayName("FDH-339 NFR-1 — toString은 RT 원문 대신 [masked]를 싣고 만료 시각은 남긴다")
  void masksRefreshTokenInToString() {
    SystemAccountRefreshTokenInternalResponse response =
        new SystemAccountRefreshTokenInternalResponse(REFRESH_TOKEN, EXPIRES_AT);

    assertThat(response.toString())
        .doesNotContain(REFRESH_TOKEN)
        .contains("refreshToken=[masked]")
        .contains("expiresAt=2026-11-06T03:00:00Z");
    assertThat(response.refreshToken()).isEqualTo(REFRESH_TOKEN);
  }
}
