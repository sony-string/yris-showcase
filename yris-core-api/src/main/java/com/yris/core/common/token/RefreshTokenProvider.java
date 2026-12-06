package com.yris.core.common.token;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * RT 발급·검증 — JWT HS256, 클레임 {@code {sub, jti, iat, exp}}, 수명 14일 (SPEC §3).
 *
 * <p>{@code sub}는 AT와 마찬가지로 <b>{@code users.uid}</b>다(§6 D-10) — 내부 id는 토큰에 싣지 않는다.
 *
 * <p>{@code jti}가 블랙리스트 키다 — 회전 시 구 {@code jti}를 잔여 수명 TTL로 등재한다(auth.md). 등재·조회 자체는 이 클래스가 아니라
 * {@code auth} 도메인의 블랙리스트가 담당한다: 여기는 Redis를 모른다.
 *
 * <p>AT와 다른 서명 키를 쓴다(SPEC §3.3) — 키가 같으면 RT를 Bearer로 내밀어 AT로 쓸 수 있고, 블랙리스트는 재발급 경로에서만 보므로 로그아웃한 RT도
 * 통과한다(케이스 45).
 */
@Component
public class RefreshTokenProvider {

  private final byte[] key;
  private final Duration ttl;
  private final Clock clock;

  public RefreshTokenProvider(TokenProperties properties, Clock clock) {
    this.key = SecretKeys.derive(properties.refreshSigningSecret());
    this.ttl = properties.refreshTokenTtl();
    this.clock = clock;
  }

  public IssuedRefreshToken issue(UUID uid) {
    Instant now = clock.instant();
    Instant expiresAt = now.plus(ttl);
    String jti = UUID.randomUUID().toString();
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder()
            .subject(uid.toString())
            .jwtID(jti)
            .issueTime(Date.from(now))
            .expirationTime(Date.from(expiresAt))
            .build();
    try {
      SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
      jwt.sign(new MACSigner(key));
      return new IssuedRefreshToken(jwt.serialize(), jti, expiresAt);
    } catch (JOSEException e) {
      throw new IllegalStateException("RT 서명에 실패했습니다.", e);
    }
  }

  public Optional<RefreshTokenClaims> verify(String token) {
    if (token == null || token.isBlank()) {
      return Optional.empty();
    }
    try {
      SignedJWT jwt = SignedJWT.parse(token);
      if (!jwt.verify(new MACVerifier(key))) {
        return Optional.empty();
      }
      JWTClaimsSet claims = jwt.getJWTClaimsSet();
      Date expiration = claims.getExpirationTime();
      if (expiration == null || !expiration.toInstant().isAfter(clock.instant())) {
        return Optional.empty();
      }
      if (claims.getJWTID() == null) {
        return Optional.empty();
      }
      return Optional.of(
          new RefreshTokenClaims(
              UUID.fromString(claims.getSubject()), claims.getJWTID(), expiration.toInstant()));
    } catch (ParseException | JOSEException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /** 발급 결과 — 블랙리스트 등재에 {@code jti}와 만료 시각(잔여 수명 TTL 산출)이 함께 필요하다. */
  public record IssuedRefreshToken(String token, String jti, Instant expiresAt) {}

  /** 검증을 통과한 RT의 클레임. */
  public record RefreshTokenClaims(UUID uid, String jti, Instant expiresAt) {}
}
