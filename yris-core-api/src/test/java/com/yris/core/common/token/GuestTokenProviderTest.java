package com.yris.core.common.token;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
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

/** 비회원 쿠키 값 — 같은 비회원으로 되돌리는 원천이고, AT·RT 자리로는 통하지 않는다. */
class GuestTokenProviderTest {

  private static final Instant NOW = Instant.parse("2026-10-28T00:00:00Z");

  private static final GuestClaims GUEST =
      new GuestClaims(UUID.fromString("019a2b3c-0000-7000-8000-000000000077"), "졸린고양이", "004213");

  private static final String ACCESS_SIGNING_SECRET = "access-signing-secret-for-unit-test";
  private static final String REFRESH_SIGNING_SECRET = "refresh-signing-secret-for-unit-test";
  private static final String TICKET_SECRET = "ticket-secret-for-unit-test";

  private final GuestTokenProvider provider = providerAt(NOW);

  @Nested
  @DisplayName("발급한 쿠키 값")
  class IssuedToken {

    @Test
    @DisplayName("번호·이름·식별 코드를 그대로 되찾는다")
    void restoresGuest() {
      assertThat(provider.verify(provider.issue(GUEST))).contains(GUEST);
    }

    @Test
    @DisplayName("sub·nickname·nicknameCode·typ·iat·exp만 싣고 typ은 guest다")
    void carriesOnlyGuestClaims() {
      Map<String, Object> claims = claimsOf(provider.issue(GUEST));

      assertThat(claims)
          .containsOnlyKeys("sub", "nickname", "nicknameCode", "typ", "iat", "exp")
          .containsEntry("typ", "guest");
    }

    @Test
    @DisplayName("수명 14일이 지나면 거부한다")
    void rejectsExpired() {
      String token = provider.issue(GUEST);

      assertThat(providerAt(NOW.plus(Duration.ofDays(14)).plusSeconds(1)).verify(token)).isEmpty();
      assertThat(providerAt(NOW.plus(Duration.ofDays(13))).verify(token)).contains(GUEST);
    }

    @Test
    @DisplayName("다시 발급하면 만료를 그때부터 14일로 다시 센다")
    void reissueRestartsLifetime() {
      Instant later = NOW.plus(Duration.ofDays(10));
      String reissued = providerAt(later).issue(GUEST);

      assertThat(claimsOf(reissued).get("exp"))
          .isEqualTo(Date.from(later.plus(Duration.ofDays(14))));
    }

    @Test
    @DisplayName("변조된 값을 거부한다")
    void rejectsTampered() {
      String token = provider.issue(GUEST);

      assertThat(provider.verify(token.substring(0, token.length() - 2) + "xy")).isEmpty();
    }
  }

  @Nested
  @DisplayName("값의 꼴")
  class Shape {

    @Test
    @DisplayName("typ이 guest가 아니면 같은 키로 서명돼도 거부한다")
    void rejectsOtherType() {
      assertThat(provider.verify(signedWithGuestKey(guestClaims().claim("typ", "member"))))
          .isEmpty();
      assertThat(provider.verify(signedWithGuestKey(guestClaims().claim("typ", null)))).isEmpty();
    }

    @Test
    @DisplayName("식별 코드가 6자리 숫자 문자열이 아니면 거부한다")
    void rejectsMalformedCode() {
      assertThat(provider.verify(signedWithGuestKey(guestClaims().claim("nicknameCode", "4213"))))
          .isEmpty();
      assertThat(provider.verify(signedWithGuestKey(guestClaims().claim("nicknameCode", 4213))))
          .isEmpty();
    }

    @Test
    @DisplayName("이름이 비었으면 거부한다")
    void rejectsBlankNickname() {
      assertThat(provider.verify(signedWithGuestKey(guestClaims().claim("nickname", " "))))
          .isEmpty();
    }
  }

  @Nested
  @DisplayName("다른 토큰과의 격리")
  class Isolation {

    @Test
    @DisplayName("회원 RT를 비회원 쿠키로 인정하지 않는다")
    void rejectsRefreshToken() {
      String refreshToken =
          new RefreshTokenProvider(properties(), Clock.fixed(NOW, ZoneOffset.UTC))
              .issue(GUEST.uid())
              .token();

      assertThat(provider.verify(refreshToken)).isEmpty();
    }

    @Test
    @DisplayName("비회원 쿠키 값을 회원 RT로 인정하지 않는다")
    void isNotAcceptedAsRefreshToken() {
      RefreshTokenProvider refreshTokenProvider =
          new RefreshTokenProvider(properties(), Clock.fixed(NOW, ZoneOffset.UTC));

      assertThat(refreshTokenProvider.verify(provider.issue(GUEST))).isEmpty();
    }

    @Test
    @DisplayName("비회원 쿠키 값을 AT로 인정하지 않는다")
    void isNotAcceptedAsAccessToken() {
      AccessTokenProvider accessTokenProvider =
          new AccessTokenProvider(properties(), Clock.fixed(NOW, ZoneOffset.UTC));

      assertThat(accessTokenProvider.verify(provider.issue(GUEST))).isEmpty();
    }

    @Test
    @DisplayName("비회원 AT를 비회원 쿠키로 인정하지 않는다")
    void rejectsGuestAccessToken() {
      String accessToken =
          new AccessTokenProvider(properties(), Clock.fixed(NOW, ZoneOffset.UTC)).issueGuest(GUEST);

      assertThat(provider.verify(accessToken)).isEmpty();
    }
  }

  private static JWTClaimsSet.Builder guestClaims() {
    return new JWTClaimsSet.Builder()
        .subject(GUEST.uid().toString())
        .claim("nickname", GUEST.nickname())
        .claim("nicknameCode", GUEST.nicknameCode())
        .claim("typ", "guest")
        .issueTime(Date.from(NOW))
        .expirationTime(Date.from(NOW.plus(Duration.ofDays(14))));
  }

  /** 제품과 같은 키로 서명한다 — 서명은 통과하고 클레임만 어긋난 값을 만들려는 것이다. */
  private static String signedWithGuestKey(JWTClaimsSet.Builder claims) {
    try {
      SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims.build());
      jwt.sign(
          new MACSigner(SecretKeys.derive(REFRESH_SIGNING_SECRET, GuestTokenProvider.KEY_PURPOSE)));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Map<String, Object> claimsOf(String token) {
    try {
      return SignedJWT.parse(token).getJWTClaimsSet().getClaims();
    } catch (ParseException e) {
      throw new IllegalStateException(e);
    }
  }

  private static GuestTokenProvider providerAt(Instant instant) {
    return new GuestTokenProvider(
        properties(),
        new GuestTokenProperties(Duration.ofDays(14)),
        Clock.fixed(instant, ZoneOffset.UTC));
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
