package com.yris.core.common.token;

import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.crypto.DirectDecrypter;
import com.nimbusds.jose.crypto.DirectEncrypter;
import com.nimbusds.jwt.EncryptedJWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.yris.core.common.AuthProvider;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 가입·재동의 티켓 발급·검증 — <b>JWE 단독</b>(alg={@code dir}, enc={@code A256GCM}), 수명 10분 (SPEC §3 · ARCH §6
 * D-2).
 *
 * <p>JWS 중첩 없이 JWE 단독인 것은 2b 확정이다: {@code A256GCM}이 AEAD라 무결성(변조 탐지)까지 함께 보장하므로 서명을 덧대도 얻는 성질이 없다.
 * 키는 서명 키와 분리된 티켓 전용 키다 — 티켓 키가 새도 AT·RT가 위조되지 않는다.
 *
 * <p>암호화하는 이유는 클레임에 프로필 3종이 실리기 때문이다 — 10분간 쿠키에 있어도 서버 밖에서 읽히지 않아야 auth.md의 "프로필을 클레임에 넣지 않는다"가
 * 지키려는 성질(수집 정보가 서버 밖에서 읽히지 않음)이 유지된다(ARCH §6 D-2 이유).
 */
@Component
public class TicketProvider {

  private final byte[] key;
  private final Duration ttl;
  private final Clock clock;

  public TicketProvider(TokenProperties properties, Clock clock) {
    this.key = SecretKeys.derive(properties.ticketSecret());
    this.ttl = properties.ticketTtl();
    this.clock = clock;
  }

  public String issue(TicketClaims claims) {
    Instant now = clock.instant();
    JWTClaimsSet.Builder builder =
        new JWTClaimsSet.Builder()
            .claim(TicketClaims.PURPOSE, claims.purpose().code())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(ttl)));
    if (claims.uid() != null) {
      builder.subject(claims.uid().toString());
    }
    if (claims.provider() != null) {
      builder.claim(TicketClaims.PROVIDER, claims.provider().name());
    }
    putIfPresent(builder, TicketClaims.PROVIDER_USER_ID, claims.providerUserId());
    putIfPresent(builder, TicketClaims.NAME, claims.name());
    putIfPresent(builder, TicketClaims.EMAIL, claims.email());
    if (claims.emailVerified() != null) {
      builder.claim(TicketClaims.EMAIL_VERIFIED, claims.emailVerified());
    }
    putIfPresent(builder, TicketClaims.PROFILE_IMAGE_URL, claims.profileImageUrl());
    if (claims.pendingPolicies() != null) {
      builder.claim(TicketClaims.PENDING_POLICIES, claims.pendingPolicies());
    }

    try {
      EncryptedJWT jwt =
          new EncryptedJWT(
              new JWEHeader(JWEAlgorithm.DIR, EncryptionMethod.A256GCM), builder.build());
      jwt.encrypt(new DirectEncrypter(key));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException("티켓 암호화에 실패했습니다.", e);
    }
  }

  /**
   * 복호화·만료·{@code purpose} 검증까지 통과한 클레임.
   *
   * <p>실패 사유(없음·변조·타 키·만료·용도 불일치)를 구분해 돌려주지 않는다 — 호출부의 응답이 어느 쪽이든 401 {@code
   * onboarding-ticket-invalid} 하나이고(SPEC §2), 구분해 알려 주면 티켓의 내부 상태를 흘린다.
   */
  public Optional<TicketClaims> decrypt(String token, TicketPurpose expected) {
    if (token == null || token.isBlank()) {
      return Optional.empty();
    }
    try {
      EncryptedJWT jwt = EncryptedJWT.parse(token);
      jwt.decrypt(new DirectDecrypter(key));
      JWTClaimsSet claims = jwt.getJWTClaimsSet();

      Date expiration = claims.getExpirationTime();
      if (expiration == null || !expiration.toInstant().isAfter(clock.instant())) {
        return Optional.empty();
      }
      Optional<TicketPurpose> purpose =
          TicketPurpose.from(claims.getStringClaim(TicketClaims.PURPOSE));
      if (purpose.isEmpty() || purpose.get() != expected) {
        return Optional.empty();
      }
      return Optional.of(toClaims(claims, purpose.get()));
    } catch (ParseException | JOSEException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  private TicketClaims toClaims(JWTClaimsSet claims, TicketPurpose purpose) throws ParseException {
    String providerName = claims.getStringClaim(TicketClaims.PROVIDER);
    List<String> pendingPolicies = claims.getStringListClaim(TicketClaims.PENDING_POLICIES);
    return new TicketClaims(
        purpose,
        claims.getSubject() == null ? null : UUID.fromString(claims.getSubject()),
        providerName == null ? null : AuthProvider.valueOf(providerName),
        claims.getStringClaim(TicketClaims.PROVIDER_USER_ID),
        claims.getStringClaim(TicketClaims.NAME),
        claims.getStringClaim(TicketClaims.EMAIL),
        emailVerifiedOf(claims.getBooleanClaim(TicketClaims.EMAIL_VERIFIED), purpose),
        claims.getStringClaim(TicketClaims.PROFILE_IMAGE_URL),
        pendingPolicies == null ? null : List.copyOf(pendingPolicies));
  }

  /**
   * 가입 티켓의 인증 여부 — 클레임이 없으면 미인증이다.
   *
   * <p>이 클레임이 생기기 전 버전이 발급한 가입 티켓이 배포 직후 티켓 수명 동안 들어올 수 있다. 거부하면 그 사이 가입하던 사람이 처음부터 다시 해야 하므로 미인증으로
   * 받고, 다음 로그인 동기화가 실제 값으로 바로잡는다.
   */
  private static Boolean emailVerifiedOf(Boolean claim, TicketPurpose purpose) {
    if (claim == null && purpose == TicketPurpose.SIGNUP) {
      return Boolean.FALSE;
    }
    return claim;
  }

  private void putIfPresent(JWTClaimsSet.Builder builder, String name, String value) {
    if (value != null) {
      builder.claim(name, value);
    }
  }
}
