package com.yris.cowatch.common.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.time.Clock;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * core가 발급한 액세스 토큰을 검증해 사용자 UUID와 계정 종류를 꺼낸다 — HTTP 인증 필터와 실시간 연결의 접속 인증이 함께 쓰는 한 자리다.
 *
 * <p>통과 조건은 HS256 서명·만료 전·{@code sub}가 UUID인 것이다. {@code jti}나 {@code purpose} 클레임이 있으면 떨어뜨린다 —
 * {@code jti}는 core 리프레시 토큰의 표지이고 {@code purpose}는 가입 티켓의 표지다. 리프레시 토큰은 core가 키를 나눠 원래 서명 단계에서 떨어지고
 * 티켓은 암호화 토큰이라 파싱부터 실패하지만, 키 설정이 잘못 매핑되거나 형식이 바뀌어도 다른 종류의 토큰이 액세스 토큰으로 통하지 않게 클레임으로 한 번 더 막는다.
 *
 * <p>키는 둘이다. 회원·시스템 계정 토큰은 액세스 토큰 시크릿의 키로, 비회원 토큰은 같은 시크릿에서 용도 표지 {@value #GUEST_KEY_PURPOSE}로 유도한
 * 키로 서명된다(core와 같은 규칙). 비회원 키를 따로 두는 것은 같은 액세스 토큰 키로 오프라인 검증하는 다른 서버(챗봇)가 비회원 토큰을 회원으로 받지 않게 하려는
 * 것이다 — 그 서버들은 이 키를 모른다.
 *
 * <p>회원 키로 서명된 토큰은 종류 클레임 {@code kind}가 문자열 {@code "SYSTEM"}이면(대소문자 구분) 시스템 계정, 없거나 다른 값·문자열이 아닌
 * 값이면 회원이다. 다만 {@code "GUEST"}면 떨어뜨린다 — 비회원은 비회원 키로만 온다. 비회원 키로 서명된 토큰은 {@code kind}가 {@code
 * "GUEST"}이고 이름({@code nickname})과 6자리 식별 코드({@code nicknameCode})가 있을 때만 비회원이고, 그 밖에는 떨어뜨린다 — 비회원은
 * core에 프로필이 없어 이름의 원천이 토큰뿐이고, 회원으로 내려 받으면 비회원이 회원 전용 기능을 쓰게 된다.
 *
 * <p>실패는 예외가 아니라 빈 결과다 — 거부 응답을 무엇으로 낼지는 부르는 쪽이 정한다(HTTP는 인자 해석기가 401, 접속 인증은 접속 거부).
 *
 * <p>빈은 {@code common.web.WebConfig}가 만든다 — 웹 슬라이스 테스트에서도 인증 필터가 함께 뜨게 하려는 것이다.
 */
public class AccessTokenVerifier {

  static final String PURPOSE_CLAIM = "purpose";

  /** 계정 종류 클레임 — core가 시스템 계정·비회원 토큰에만 싣는다. */
  static final String KIND_CLAIM = "kind";

  /** 시스템 계정의 종류 값. */
  static final String SYSTEM_KIND = "SYSTEM";

  /** 비회원의 종류 값. */
  static final String GUEST_KIND = "GUEST";

  /** 비회원 토큰 서명 키의 용도 표지 — core가 같은 문자열로 같은 키를 유도한다. 바꾸면 두 서버를 함께 배포한다. */
  static final String GUEST_KEY_PURPOSE = "cowatch-guest-access";

  /** 비회원 토큰의 이름 클레임. */
  static final String NICKNAME_CLAIM = "nickname";

  /** 비회원 토큰의 식별 코드 클레임 — 0을 채운 6자리 숫자 문자열이다. */
  static final String NICKNAME_CODE_CLAIM = "nicknameCode";

  private static final Pattern NICKNAME_CODE = Pattern.compile("\\d{6}");

  /** {@link UUID#fromString}은 자리 수가 모자란 표기도 받아 준다. 토큰의 {@code sub}는 표준 36자 표기만 받는다. */
  private static final Pattern CANONICAL_UUID =
      Pattern.compile(
          "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

  private final byte[] memberKey;
  private final byte[] guestKey;
  private final Clock clock;

  /**
   * @param accessSigningSecret core의 액세스 토큰 서명 시크릿과 같은 값. 리프레시·가입 티켓 키는 받지 않는다 — 받지 않은 키로 서명된 토큰은
   *     서명 단계에서 떨어진다
   * @param clock 만료 판정의 시각 원천
   */
  public AccessTokenVerifier(String accessSigningSecret, Clock clock) {
    this.memberKey = SecretKeys.derive(accessSigningSecret);
    this.guestKey = SecretKeys.derive(accessSigningSecret, GUEST_KEY_PURPOSE);
    this.clock = clock;
  }

  /**
   * 토큰을 검증한다.
   *
   * @param token {@code Bearer } 접두를 뗀 토큰 문자열. null·빈 값이면 빈 결과
   * @return 통과한 토큰의 {@code sub}·계정 종류와 비회원이면 그 이름. 서명·만료·클레임 중 하나라도 어긋나면 빈 결과
   */
  public Optional<VerifiedAccessToken> verify(String token) {
    if (token == null || token.isBlank()) {
      return Optional.empty();
    }
    try {
      SignedJWT jwt = SignedJWT.parse(token);
      if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())) {
        return Optional.empty();
      }
      boolean memberSigned = jwt.verify(new MACVerifier(memberKey));
      if (!memberSigned && !jwt.verify(new MACVerifier(guestKey))) {
        return Optional.empty();
      }
      JWTClaimsSet claims = jwt.getJWTClaimsSet();
      if (claims.getJWTID() != null || claims.getClaim(PURPOSE_CLAIM) != null) {
        return Optional.empty();
      }
      Date expiration = claims.getExpirationTime();
      if (expiration == null || !expiration.toInstant().isAfter(clock.instant())) {
        return Optional.empty();
      }
      String subject = claims.getSubject();
      if (subject == null || !CANONICAL_UUID.matcher(subject).matches()) {
        return Optional.empty();
      }
      UUID userId = UUID.fromString(subject);
      return memberSigned ? memberOrSystem(userId, claims) : guest(userId, claims);
    } catch (ParseException | JOSEException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /**
   * 회원 키로 서명된 토큰 — {@code getStringClaim}은 문자열이 아닌 값에 예외를 내 토큰째 떨어뜨리므로 쓰지 않는다.
   *
   * @return {@code kind}가 {@code "GUEST"}면 빈 결과 — 비회원 표시가 회원 키에 실려 오는 일은 없어야 한다
   */
  private static Optional<VerifiedAccessToken> memberOrSystem(UUID userId, JWTClaimsSet claims) {
    Object kind = claims.getClaim(KIND_CLAIM);
    if (SYSTEM_KIND.equals(kind)) {
      return Optional.of(VerifiedAccessToken.system(userId));
    }
    if (GUEST_KIND.equals(kind)) {
      return Optional.empty();
    }
    return Optional.of(VerifiedAccessToken.member(userId));
  }

  /** 비회원 키로 서명된 토큰 — {@code kind}가 {@code "GUEST"}이고 이름·식별 코드의 꼴이 맞을 때만 받는다. */
  private static Optional<VerifiedAccessToken> guest(UUID userId, JWTClaimsSet claims) {
    if (GUEST_KIND.equals(claims.getClaim(KIND_CLAIM))
        && claims.getClaim(NICKNAME_CLAIM) instanceof String nickname
        && !nickname.isBlank()
        && claims.getClaim(NICKNAME_CODE_CLAIM) instanceof String code
        && NICKNAME_CODE.matcher(code).matches()) {
      return Optional.of(VerifiedAccessToken.guest(userId, nickname, code));
    }
    return Optional.empty();
  }
}
