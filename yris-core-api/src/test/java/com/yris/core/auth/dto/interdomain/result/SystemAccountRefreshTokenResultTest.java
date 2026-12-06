package com.yris.core.auth.dto.interdomain.result;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 첫 RT 발급 결과의 문자열 표현 — SPEC-FDH-336-core-be NFR-1(기록에 토큰 값 0건)의 단위 분이다.
 *
 * <p>record 기본 {@code toString}은 모든 칸을 그대로 싣는다. 누가 결과를 통째로 로그에 찍으면 RT 원문이 남는다 — 케이스 20은 지금 경로의 출력만
 * 보므로 이 자리는 따로 막는다.
 */
class SystemAccountRefreshTokenResultTest {

  private static final String REFRESH_TOKEN = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIwMTk5YTRlNyJ9.sig";

  private static final Instant EXPIRES_AT = Instant.parse("2026-11-06T03:00:00Z");

  @Test
  @DisplayName("FDH-339 NFR-1 — toString은 RT 원문 대신 [masked]를 싣고 만료 시각은 남긴다")
  void masksRefreshTokenInToString() {
    SystemAccountRefreshTokenResult result =
        new SystemAccountRefreshTokenResult(REFRESH_TOKEN, EXPIRES_AT);

    assertThat(result.toString())
        .doesNotContain(REFRESH_TOKEN)
        .contains("refreshToken=[masked]")
        .contains("expiresAt=2026-11-06T03:00:00Z");
    // 가리는 것은 문자열 표현뿐이다 — 값은 그대로 꺼낼 수 있다.
    assertThat(result.refreshToken()).isEqualTo(REFRESH_TOKEN);
  }
}
