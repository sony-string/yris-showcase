package com.yris.cowatch.room.controller.external;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.common.security.SecretKeys;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.dto.api.external.request.StubTokenRequest;
import com.yris.cowatch.room.dto.api.external.response.StubTokenResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 대체 구현의 토큰 발급 — 고정 사용자 넷의 액세스 토큰을 서버가 검증하는 것과 같은 서명 키로 만든다. 확장·채팅 개발자가 core 없이 접속·호출할 수 있게 한다.
 *
 * <p>토큰 모양(HS256, {@code sub·iat·exp})은 core 액세스 토큰과 같고 수명만 12시간으로 길다. {@code stub} 프로파일에서만 뜬다.
 */
@RestController
@Profile("stub")
public class StubTokenController {

  static final Duration TOKEN_TTL = Duration.ofHours(12);

  private final byte[] key;
  private final Clock clock;

  public StubTokenController(
      @Value("${yris.auth.token.access-signing-secret}") String accessSigningSecret, Clock clock) {
    this.key = SecretKeys.derive(accessSigningSecret);
    this.clock = clock;
  }

  /**
   * @param request 사용자 이름 — {@code U1}~{@code U4} 밖이면 400 {@code invalid-request}
   */
  @PostMapping("/stub/tokens")
  public StubTokenResponse issue(@RequestBody StubTokenRequest request) {
    UUID userId = request.user() == null ? null : StubFixtures.USERS.get(request.user());
    if (userId == null) {
      throw new InvalidRequestException();
    }
    Instant now = clock.instant();
    Instant expiresAt = now.plus(TOKEN_TTL);
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder()
            .subject(userId.toString())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(expiresAt))
            .build();
    try {
      SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
      jwt.sign(new MACSigner(key));
      return new StubTokenResponse(jwt.serialize(), expiresAt);
    } catch (JOSEException e) {
      throw new IllegalStateException("대체 토큰 서명에 실패했습니다.", e);
    }
  }
}
