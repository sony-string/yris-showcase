package com.yris.core.common.token;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;
import com.yris.core.common.AuthProvider;
import com.yris.core.common.UserKind;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * AT 발급·검증 — 서명·만료만 보고, 티켓·RT는 절대 통과시키지 않는다(케이스 13·45의 단위 분).
 *
 * <p>계정 종류 클레임은 SPEC-FDH-336-core-be 케이스 14·15의 단위 분이다.
 */
class AccessTokenProviderTest {

  private static final Instant NOW = Instant.parse("2026-07-22T00:00:00Z");

  /** 토큰의 사용자 식별자는 내부 id가 아니라 {@code users.uid}다(§6 D-10). */
  private static final UUID UID = UUID.fromString("0197f9a0-0000-7000-8000-000000000042");

  private static final String ACCESS_SIGNING_SECRET = "access-signing-secret-for-unit-test";
  private static final String REFRESH_SIGNING_SECRET = "refresh-signing-secret-for-unit-test";
  private static final String TICKET_SECRET = "ticket-secret-for-unit-test";

  private final AccessTokenProvider provider = providerAt(NOW);

  @Nested
  @DisplayName("발급한 AT")
  class IssuedToken {

    @Test
    @DisplayName("사용자 식별자를 복원한다")
    void restoresSubject() {
      assertThat(provider.verify(provider.issue(UID))).contains(UID);
    }

    @Test
    @DisplayName("수명 10분이 지나면 거부한다")
    void rejectsExpired() {
      String token = provider.issue(UID);

      assertThat(providerAt(NOW.plus(Duration.ofMinutes(11))).verify(token)).isEmpty();
      assertThat(providerAt(NOW.plus(Duration.ofMinutes(9))).verify(token)).contains(UID);
    }

    @Test
    @DisplayName("변조된 토큰을 거부한다")
    void rejectsTampered() {
      String token = provider.issue(UID);

      assertThat(provider.verify(token.substring(0, token.length() - 2) + "xy")).isEmpty();
    }
  }

  @Nested
  @DisplayName("계정 종류 클레임")
  class KindClaim {

    @Test
    @DisplayName("FDH-339 케이스 14 — 시스템 계정 AT만 kind=SYSTEM을 더하고 회원 AT는 sub·iat·exp 셋뿐이다")
    void addsKindOnlyForSystemAccount() {
      Map<String, Object> system = claimsOf(provider.issue(UID, UserKind.SYSTEM));
      assertThat(system).containsOnlyKeys("sub", "iat", "exp", "kind");
      assertThat(system.get("kind")).isEqualTo("SYSTEM");

      // 회원은 칸 자체가 없다 — null로도 싣지 않는다. 종류를 주지 않은 발급도 회원과 같다.
      assertThat(claimsOf(provider.issue(UID, UserKind.MEMBER)))
          .containsOnlyKeys("sub", "iat", "exp");
      assertThat(claimsOf(provider.issue(UID))).containsOnlyKeys("sub", "iat", "exp");
    }

    @Test
    @DisplayName("FDH-339 케이스 15 — kind 클레임이 붙은 AT도 검증을 통과해 uid를 돌려준다")
    void verifiesTokenWithKindClaim() {
      assertThat(provider.verify(provider.issue(UID, UserKind.SYSTEM))).contains(UID);
    }

    @Test
    @DisplayName("비회원 AT는 kind=GUEST와 이름·식별 코드를 더하고 jti·purpose는 싣지 않는다")
    void guestTokenCarriesKindAndDisplayName() {
      Map<String, Object> guest =
          claimsOf(provider.issueGuest(new GuestClaims(UID, "졸린고양이", "004213")));

      assertThat(guest)
          .containsOnlyKeys("sub", "iat", "exp", "kind", "nickname", "nicknameCode")
          .containsEntry("sub", UID.toString())
          .containsEntry("kind", "GUEST")
          .containsEntry("nickname", "졸린고양이")
          .containsEntry("nicknameCode", "004213");
    }

    @Test
    @DisplayName("비회원 AT도 수명은 회원과 같은 10분이다")
    void guestTokenHasMemberLifetime() {
      Map<String, Object> guest =
          claimsOf(provider.issueGuest(new GuestClaims(UID, "졸린고양이", "004213")));

      assertThat(((Date) guest.get("exp")).toInstant()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
    }
  }

  @Nested
  @DisplayName("비회원 AT의 서명 키")
  class GuestKey {

    /**
     * 이 클래스로 한 번 만들어 같이보기 서버 시험에도 같은 문자열을 박아 둔 비회원 AT — 서버 로컬 기본 시크릿, 만료 2099년. 두 서버의 키 유도가 어긋나면 한쪽
     * 시험이 떨어진다.
     */
    private static final String GUEST_TOKEN_VECTOR =
        "eyJhbGciOiJIUzI1NiJ9"
            + ".eyJuaWNrbmFtZSI6IuyhuOumsOqzoOyWkeydtCIsInN1YiI6IjAwMDAwMDAwLTAwMDAtNzAwMC04"
            + "MDAwLTAwMDAwMDAwMDBhYSIsIm5pY2tuYW1lQ29kZSI6IjAwNDIxMyIsImV4cCI6NDA3MDkwODgw"
            + "MCwiaWF0Ijo0MDcwOTA4MjAwLCJraW5kIjoiR1VFU1QifQ"
            + ".w97Nt4HqUWGTuYVah2ShFnOuX43QDFrcIFU7ZQBPGKg";

    private static final String LOCAL_ACCESS_SECRET =
        "example-access-signing-secret-for-tests";

    @Test
    @DisplayName("회원 키 검증은 비회원 AT를 모르는 토큰으로 떨어뜨린다 — core 회원 인증과 챗봇이 회원으로 받지 않는다")
    void memberVerificationRejectsGuestToken() {
      assertThat(provider.verify(provider.issueGuest(new GuestClaims(UID, "졸린고양이", "004213"))))
          .isEmpty();
    }

    @Test
    @DisplayName("AT 시크릿에서 용도 표지 cowatch-guest-access로 유도한 키로 서명한다 — 같이보기 서버와 맞춘 고정 벡터")
    void signsWithDerivedGuestKey() throws ParseException, JOSEException {
      TokenProperties local =
          new TokenProperties(
              LOCAL_ACCESS_SECRET,
              REFRESH_SIGNING_SECRET,
              TICKET_SECRET,
              Duration.ofMinutes(10),
              Duration.ofDays(14),
              Duration.ofMinutes(10));
      AccessTokenProvider at2099 =
          new AccessTokenProvider(
              local, Clock.fixed(Instant.parse("2098-12-31T23:50:00Z"), ZoneOffset.UTC));

      String token =
          at2099.issueGuest(
              new GuestClaims(
                  UUID.fromString("00000000-0000-7000-8000-0000000000aa"), "졸린고양이", "004213"));

      // 클레임 직렬화 순서는 라이브러리 몫이라 문자열이 아니라 서명과 클레임으로 맞춘다.
      MACVerifier guestKey =
          new MACVerifier(SecretKeys.derive(LOCAL_ACCESS_SECRET, "cowatch-guest-access"));
      assertThat(SignedJWT.parse(token).verify(guestKey)).isTrue();
      assertThat(SignedJWT.parse(GUEST_TOKEN_VECTOR).verify(guestKey)).isTrue();
      assertThat(claimsOf(token)).isEqualTo(claimsOf(GUEST_TOKEN_VECTOR));
    }
  }

  @Nested
  @DisplayName("티켓 격리")
  class TicketIsolation {

    @Test
    @DisplayName("티켓을 AT로 인정하지 않는다")
    void rejectsTicket() {
      String ticket =
          new TicketProvider(properties(), Clock.fixed(NOW, ZoneOffset.UTC))
              .issue(
                  TicketClaims.signup(
                      AuthProvider.GOOGLE, "google-sub-1", "김영표", "member@example.com", true, null));

      assertThat(provider.verify(ticket)).isEmpty();
    }
  }

  @Nested
  @DisplayName("RT 격리")
  class RefreshTokenIsolation {

    @Test
    @DisplayName("RT를 AT로 인정하지 않는다")
    void rejectsRefreshToken() {
      String refreshToken =
          new RefreshTokenProvider(properties(), Clock.fixed(NOW, ZoneOffset.UTC))
              .issue(UID)
              .token();

      assertThat(provider.verify(refreshToken)).isEmpty();
    }
  }

  private static Map<String, Object> claimsOf(String token) {
    try {
      return SignedJWT.parse(token).getJWTClaimsSet().getClaims();
    } catch (ParseException e) {
      throw new IllegalStateException(e);
    }
  }

  private static AccessTokenProvider providerAt(Instant instant) {
    return new AccessTokenProvider(properties(), Clock.fixed(instant, ZoneOffset.UTC));
  }

  private static TokenProperties properties() {
    return new TokenProperties(
        ACCESS_SIGNING_SECRET,
        REFRESH_SIGNING_SECRET,
        TICKET_SECRET,
        Duration.ofMinutes(10),
        Duration.ofDays(14),
        Duration.ofMinutes(10));
  }
}
