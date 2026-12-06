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
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 비회원 쿠키({@code yris_grt}) 값 발급·검증 — JWT HS256, 클레임 {@code {sub, nickname, nicknameCode, typ, iat,
 * exp}}, 수명 14일.
 *
 * <p>비회원은 DB 행이 없으므로 같은 브라우저가 같은 비회원으로 돌아오게 하는 것은 이 값 하나다. 이름과 식별 코드까지 싣는 것도 그래서다 — 재발급 때 되찾을 원천이 이
 * 값 말고는 없다.
 *
 * <p>키는 RT 시크릿에서 용도 표지를 붙여 유도한다. AT 키와 같으면 이 값을 Bearer로 내밀어 14일짜리 AT로 쓸 수 있고, RT 키와 같으면 회원 재발급 쿠키
 * 자리에 넣어 볼 수 있다 — 키를 갈라 두 경로를 서명 단계에서 끊는다. 클레임으로도 한 번 더 가른다: 이 값에는 {@code jti}가 없어 RT 검증을 통과하지 못하고,
 * RT에는 {@code typ}이 없어 여기를 통과하지 못한다.
 */
@Component
public class GuestTokenProvider {

  static final String TYPE_CLAIM = "typ";
  static final String GUEST_TYPE = "guest";

  static final String KEY_PURPOSE = "guest-cookie";

  /** 식별 코드는 0을 채운 6자리 숫자 문자열이다. */
  private static final Pattern NICKNAME_CODE = Pattern.compile("\\d{6}");

  private final byte[] key;
  private final Duration ttl;
  private final Clock clock;

  public GuestTokenProvider(
      TokenProperties tokenProperties, GuestTokenProperties guestProperties, Clock clock) {
    this.key = SecretKeys.derive(tokenProperties.refreshSigningSecret(), KEY_PURPOSE);
    this.ttl = guestProperties.ttl();
    this.clock = clock;
  }

  /** 지금부터 수명만큼 유효한 쿠키 값 — 재발급도 이 메서드로 다시 서명해 만료를 처음부터 센다. */
  public String issue(GuestClaims guest) {
    Instant now = clock.instant();
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder()
            .subject(guest.uid().toString())
            .claim(AccessTokenProvider.NICKNAME_CLAIM, guest.nickname())
            .claim(AccessTokenProvider.NICKNAME_CODE_CLAIM, guest.nicknameCode())
            .claim(TYPE_CLAIM, GUEST_TYPE)
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(ttl)))
            .build();
    try {
      SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
      jwt.sign(new MACSigner(key));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException("비회원 쿠키 서명에 실패했습니다.", e);
    }
  }

  /** 서명·종류·만료와 세 값의 꼴을 통과한 비회원 신원. 실패는 빈 Optional이다 — 새 비회원을 만들지는 호출부가 정한다. */
  public Optional<GuestClaims> verify(String token) {
    if (token == null || token.isBlank()) {
      return Optional.empty();
    }
    try {
      SignedJWT jwt = SignedJWT.parse(token);
      if (!jwt.verify(new MACVerifier(key))) {
        return Optional.empty();
      }
      JWTClaimsSet claims = jwt.getJWTClaimsSet();
      if (!GUEST_TYPE.equals(claims.getClaim(TYPE_CLAIM))) {
        return Optional.empty();
      }
      Date expiration = claims.getExpirationTime();
      if (expiration == null || !expiration.toInstant().isAfter(clock.instant())) {
        return Optional.empty();
      }
      if (claims.getSubject() == null
          || !(claims.getClaim(AccessTokenProvider.NICKNAME_CLAIM) instanceof String nickname)
          || nickname.isBlank()
          || !(claims.getClaim(AccessTokenProvider.NICKNAME_CODE_CLAIM) instanceof String code)
          || !NICKNAME_CODE.matcher(code).matches()) {
        return Optional.empty();
      }
      return Optional.of(new GuestClaims(UUID.fromString(claims.getSubject()), nickname, code));
    } catch (ParseException | JOSEException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }
}
