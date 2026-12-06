package com.yris.cowatch.testsupport;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * core와 같은 방식(HS256, 키 = 시크릿의 SHA-256)으로 서명한 토큰을 만든다 — 인증이 필요한 엔드포인트를 부르는 테스트용이다.
 *
 * <p>키 유도를 서버 코드({@code SecretKeys})에서 빌려 오지 않고 여기서 따로 계산한다. 같은 코드를 쓰면 유도 규칙이 core와 어긋나도 양쪽이 함께 어긋나
 * 테스트가 초록으로 남는다.
 */
public final class TestTokens {

  /** 서버 로컬·테스트 기본 시크릿 — core 로컬 기본값과 같다. */
  public static final String LOCAL_SECRET =
      "example-access-signing-secret-for-tests";

  /** 비회원 토큰 키의 용도 표지 — core가 같은 문자열로 비회원 키를 유도한다. */
  public static final String GUEST_KEY_PURPOSE = "cowatch-guest-access";

  private TestTokens() {}

  /** 기본 시크릿으로 서명한 10분짜리 액세스 토큰. */
  public static String access(UUID userId) {
    return sign(LOCAL_SECRET, accessClaims(userId.toString(), Duration.ofMinutes(10)).build());
  }

  /**
   * 기본 시크릿으로 서명한 10분짜리 시스템 계정(봇) 액세스 토큰 — core가 시스템 계정에만 싣는 종류 클레임 {@code kind: "SYSTEM"}을 더한다. 회원
   * 토큰({@link #access})에는 그 클레임이 없다.
   */
  public static String systemAccess(UUID userId) {
    return sign(
        LOCAL_SECRET,
        accessClaims(userId.toString(), Duration.ofMinutes(10)).claim("kind", "SYSTEM").build());
  }

  /**
   * 기본 시크릿의 비회원 키로 서명한 10분짜리 비회원 액세스 토큰 — core가 비회원에게 싣는 {@code kind: "GUEST"}와 이름·식별 코드를 더한다.
   * core의 비회원 발급 경로에 기대지 않고 같은 모양을 여기서 만든다.
   *
   * @param nickname 토큰이 나르는 이름
   * @param nicknameCode 0을 채운 6자리 식별 코드
   */
  public static String guestAccess(UUID userId, String nickname, String nicknameCode) {
    return signGuest(
        LOCAL_SECRET,
        accessClaims(userId.toString(), Duration.ofMinutes(10))
            .claim("kind", "GUEST")
            .claim("nickname", nickname)
            .claim("nicknameCode", nicknameCode)
            .build());
  }

  /**
   * 액세스 토큰 클레임 {@code {sub, iat, exp}} — 여기에 클레임을 더해 다른 종류의 토큰을 흉내 낸다.
   *
   * @param subject {@code sub} 값 그대로
   * @param ttl 지금부터의 수명. 음수면 이미 만료된 토큰
   */
  public static JWTClaimsSet.Builder accessClaims(String subject, Duration ttl) {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .subject(subject)
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plus(ttl)));
  }

  /** 주어진 시크릿으로 HS256 서명한다 — 회원·시스템 계정 토큰의 키다. */
  public static String sign(String secret, JWTClaimsSet claims) {
    return signWithKey(sha256(secret), claims);
  }

  /** 주어진 시크릿에서 비회원 용도 표지로 유도한 키(시크릿 + NUL + 표지의 SHA-256)로 HS256 서명한다. */
  public static String signGuest(String secret, JWTClaimsSet claims) {
    return signWithKey(sha256(secret + '\u0000' + GUEST_KEY_PURPOSE), claims);
  }

  private static String signWithKey(byte[] key, JWTClaimsSet claims) {
    try {
      SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
      jwt.sign(new MACSigner(key));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }

  private static byte[] sha256(String secret) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
