package com.yris.core.common.token;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.yris.core.common.UserKind;
import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * AT 발급·검증 — JWT HS256, 클레임 {@code {sub, iat, exp}}, 수명 10분 (SPEC §3).
 *
 * <p>{@code sub}는 <b>{@code users.uid}</b>다(§6 D-10) — JWT payload는 누구나 디코드하므로 내부 auto-increment
 * {@code id}는 토큰에 싣지 않는다. 내부 id로의 환산은 인증 경계({@code AccessTokenAuthenticationFilter}) 한 곳이 맡는다.
 *
 * <p>{@code jti}가 없다 — AT는 블랙리스트 대상이 아니라 키로 쓸 일이 없다(auth.md 2026-07-15 갱신). 검증도 <b>서명·만료만</b> 하고
 * Redis를 타지 않는다.
 *
 * <p>RT는 AT와 다른 키로 서명되므로 Bearer로 내밀어도 서명 검증에서 떨어진다(케이스 45) — 블랙리스트를 보지 않는 이 경로에서 로그아웃한 RT를 막는 것은 키
 * 분리뿐이다.
 *
 * <p>{@code purpose} 클레임이 실린 토큰은 검증에서 떨어뜨린다 — 티켓을 Bearer로 들이미는 경로를 막는 이중 방어다(ARCH §6 D-2). 티켓은 애초에
 * JWE라 여기서 파싱 자체가 실패하지만, 형식이 바뀌어도 격리가 유지되게 클레임으로도 막는다.
 *
 * <p>시스템 계정의 AT에만 {@code kind} 클레임({@code "SYSTEM"})을 더 싣는다(ARCH-FDH-336 LD-7 · SD-16) — 같이보기 서버가 이
 * 값으로 봇을 가린다. 회원 AT는 지금과 같은 세 클레임이고 {@code kind} 칸 자체가 없다. 검증은 이 클레임을 보지 않는다 — 서명·purpose·만료·sub만
 * 본다.
 *
 * <p>비회원 AT는 같은 수명에 {@code kind}({@code "GUEST"})와 이름·식별 코드를 싣고, <b>회원 AT와 다른 키</b>로 서명한다({@link
 * #issueGuest}). 키는 AT 시크릿에서 용도 표지 {@value #GUEST_KEY_PURPOSE}를 붙여 유도한다 — 새 배포 시크릿 없이 키만 가른다. 이 키를
 * 아는 곳은 core와 같이보기 서버뿐이라, 같은 AT 키로 오프라인 검증하는 다른 서버(챗봇)와 이 클래스의 {@link #verify}는 비회원 AT를 서명 단계에서 모르는
 * 토큰으로 떨어뜨린다. 같은 키였다면 그 서버들이 비회원을 회원으로 받는다. 같이보기 서버는 비회원의 이름을 조회할 곳이 없어 토큰에서 읽는다.
 */
@Component
public class AccessTokenProvider {

  /**
   * 시스템 계정·비회원 AT에만 실리는 계정 종류 클레임 이름 — 시스템 계정은 {@link UserKind#name()}, 비회원은 {@link #GUEST_KIND}다.
   */
  public static final String KIND_CLAIM = "kind";

  /** 비회원의 계정 종류 값 — {@code users.kind}에는 없는 값이다. 비회원은 행이 없다. */
  public static final String GUEST_KIND = "GUEST";

  /** 비회원 AT·쿠키가 싣는 발급 이름 클레임. */
  public static final String NICKNAME_CLAIM = "nickname";

  /** 비회원 AT·쿠키가 싣는 식별 코드 클레임 — 0을 채운 6자리 문자열이다. */
  public static final String NICKNAME_CODE_CLAIM = "nicknameCode";

  /** 비회원 AT 서명 키의 용도 표지 — 같이보기 서버가 같은 문자열로 같은 키를 유도한다. 바꾸면 두 서버를 함께 배포한다. */
  static final String GUEST_KEY_PURPOSE = "cowatch-guest-access";

  private final byte[] key;
  private final byte[] guestKey;
  private final java.time.Duration ttl;
  private final Clock clock;

  public AccessTokenProvider(TokenProperties properties, Clock clock) {
    this.key = SecretKeys.derive(properties.accessSigningSecret());
    this.guestKey = SecretKeys.derive(properties.accessSigningSecret(), GUEST_KEY_PURPOSE);
    this.ttl = properties.accessTokenTtl();
    this.clock = clock;
  }

  /** 회원 AT — {@link #issue(UUID, UserKind)}에 {@code MEMBER}를 준 것과 같다. */
  public String issue(UUID uid) {
    return issue(uid, UserKind.MEMBER);
  }

  /** 계정 종류에 맞춘 AT. {@code SYSTEM}이면 {@code kind} 클레임을 더하고, 그 밖에는 클레임을 싣지 않는다(null로도 싣지 않는다). */
  public String issue(UUID uid, UserKind kind) {
    JWTClaimsSet.Builder builder = baseClaims(uid);
    if (kind == UserKind.SYSTEM) {
      builder.claim(KIND_CLAIM, kind.name());
    }
    return sign(builder.build(), key);
  }

  /** 비회원 AT — 회원 AT의 세 클레임에 {@code kind}·{@code nickname}·{@code nicknameCode}를 더해 비회원 키로 서명한다. */
  public String issueGuest(GuestClaims guest) {
    return sign(
        baseClaims(guest.uid())
            .claim(KIND_CLAIM, GUEST_KIND)
            .claim(NICKNAME_CLAIM, guest.nickname())
            .claim(NICKNAME_CODE_CLAIM, guest.nicknameCode())
            .build(),
        guestKey);
  }

  private JWTClaimsSet.Builder baseClaims(UUID uid) {
    Instant now = clock.instant();
    return new JWTClaimsSet.Builder()
        .subject(uid.toString())
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plus(ttl)));
  }

  private static String sign(JWTClaimsSet claims, byte[] signingKey) {
    try {
      SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
      jwt.sign(new MACSigner(signingKey));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException("AT 서명에 실패했습니다.", e);
    }
  }

  /**
   * 회원 키 서명·만료를 통과한 토큰의 {@code uid}. 실패는 예외가 아니라 빈 Optional이다 — 판정과 응답 결정은 호출부 몫이다. 비회원 AT는 키가 달라 늘
   * 빈 결과다.
   */
  public Optional<UUID> verify(String token) {
    if (token == null || token.isBlank()) {
      return Optional.empty();
    }
    try {
      SignedJWT jwt = SignedJWT.parse(token);
      if (!jwt.verify(new MACVerifier(key))) {
        return Optional.empty();
      }
      JWTClaimsSet claims = jwt.getJWTClaimsSet();
      if (claims.getClaim(TicketClaims.PURPOSE) != null) {
        return Optional.empty();
      }
      Date expiration = claims.getExpirationTime();
      if (expiration == null || !expiration.toInstant().isAfter(clock.instant())) {
        return Optional.empty();
      }
      return Optional.of(UUID.fromString(claims.getSubject()));
    } catch (ParseException | JOSEException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }
}
