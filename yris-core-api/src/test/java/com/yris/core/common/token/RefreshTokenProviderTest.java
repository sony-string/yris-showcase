package com.yris.core.common.token;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.token.RefreshTokenProvider.IssuedRefreshToken;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** RT 발급·검증 — {@code jti}가 블랙리스트 키라 회전·거부의 전제가 된다(auth.md). */
class RefreshTokenProviderTest {

  private static final Instant NOW = Instant.parse("2026-07-22T00:00:00Z");

  /** 토큰의 사용자 식별자는 내부 id가 아니라 {@code users.uid}다(§6 D-10). */
  private static final UUID UID = UUID.fromString("0197f9a0-0000-7000-8000-000000000042");

  private final RefreshTokenProvider provider = providerAt(NOW);

  @Nested
  @DisplayName("발급")
  class Issue {

    @Test
    @DisplayName("사용자·jti·만료 시각을 복원한다")
    void restoresClaims() {
      IssuedRefreshToken issued = provider.issue(UID);

      assertThat(provider.verify(issued.token()))
          .get()
          .extracting(claims -> claims.uid(), claims -> claims.jti(), claims -> claims.expiresAt())
          .containsExactly(UID, issued.jti(), NOW.plus(Duration.ofDays(14)));
    }

    @Test
    @DisplayName("발급할 때마다 다른 jti를 붙인다")
    void issuesDistinctJti() {
      assertThat(provider.issue(UID).jti()).isNotEqualTo(provider.issue(UID).jti());
    }
  }

  @Nested
  @DisplayName("검증 실패")
  class Rejection {

    @Test
    @DisplayName("수명 14일이 지나면 거부한다")
    void rejectsExpired() {
      String token = provider.issue(UID).token();

      assertThat(providerAt(NOW.plus(Duration.ofDays(15))).verify(token)).isEmpty();
    }

    @Test
    @DisplayName("변조된 토큰을 거부한다")
    void rejectsTampered() {
      String token = provider.issue(UID).token();

      assertThat(provider.verify(token.substring(0, token.length() - 2) + "xy")).isEmpty();
    }

    @Test
    @DisplayName("AT를 RT로 인정하지 않는다")
    void rejectsAccessToken() {
      String accessToken =
          new AccessTokenProvider(properties(), Clock.fixed(NOW, ZoneOffset.UTC)).issue(UID);

      assertThat(provider.verify(accessToken)).isEmpty();
    }
  }

  private static RefreshTokenProvider providerAt(Instant instant) {
    return new RefreshTokenProvider(properties(), Clock.fixed(instant, ZoneOffset.UTC));
  }

  private static TokenProperties properties() {
    return new TokenProperties(
        "access-signing-secret-for-unit-test",
        "refresh-signing-secret-for-unit-test",
        "ticket-secret-for-unit-test",
        Duration.ofMinutes(10),
        Duration.ofDays(14),
        Duration.ofMinutes(10));
  }
}
