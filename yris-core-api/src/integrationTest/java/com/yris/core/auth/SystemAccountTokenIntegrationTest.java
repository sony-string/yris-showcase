package com.yris.core.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.yris.core.auth.service.SystemAccountTokenService;
import com.yris.core.common.security.AuthCookies;
import com.yris.core.common.token.RefreshTokenProvider;
import com.yris.core.common.token.RefreshTokenProvider.RefreshTokenClaims;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.policy.service.PolicyService;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.AuthTestData;
import com.yris.core.testsupport.CapturedLogs;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 시스템 계정 첫 RT와 그 RT의 세션 갱신 (SPEC-FDH-336-core-be 케이스 1~3·6~8·12·20).
 *
 * <p>계정은 어드민 서버가 쓰는 모양 그대로 SQL로 심는다 — core에는 시스템 계정을 만드는 경로가 없다(SD-15). 요청은 내부 포트로 들어온 것으로 맞춘다. 전체
 * 컨텍스트라 내부 포트 가드가 뜨고, MockMvc 요청의 로컬 포트 기본값(80)으로는 내부 컨트롤러에 닿지 않는다. 실제 두 커넥터는 {@code
 * InternalPortGuardIntegrationTest}가 본다(케이스 5).
 *
 * <p>{@code @MockitoSpyBean}이 컨텍스트 캐시 키를 가르므로 이 클래스는 별도 컨텍스트를 부팅한다 — 「발급하지 않았다」·「동의 판정을 하지 않았다」를 호출
 * 횟수로 봐야 해서다. 스파이는 진짜를 감싸 동작은 그대로다.
 */
@ExtendWith(OutputCaptureExtension.class)
class SystemAccountTokenIntegrationTest extends AuthIntegrationTestSupport {

  private static final String PATH = "/v1/internal/system-accounts/{uid}/refresh-tokens";

  /** 내부 포트 기본값 — 이 테스트는 설정을 덮지 않는다. */
  private static final int INTERNAL_PORT = 8081;

  private static final String ISSUED_LOG = "auth.system-account.refresh-token issued";

  @MockitoSpyBean private RefreshTokenProvider refreshTokenProvider;
  @MockitoSpyBean private PolicyService policyService;

  /** 시스템 계정 S 진격봇. */
  private long systemId;

  private UUID systemUid;

  @BeforeEach
  void seedSystemAccount() {
    systemId = data.systemAccount("진격봇");
    systemUid = data.uidOf(systemId);
  }

  @Nested
  @DisplayName("첫 RT 발급")
  class Issue {

    @Test
    @DisplayName("FDH-339 케이스 1 — 활성 시스템 계정이면 200이고 본문은 회원과 같은 규칙의 RT와 그 만료 시각 둘뿐이며 RT 쿠키가 없다")
    void issuesFirstRefreshToken() throws ParseException {
      MvcTestResult result = issue(systemUid);

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .extractingPath("$")
          .asMap()
          .containsOnlyKeys("refreshToken", "expiresAt");
      String refreshToken = JsonPath.read(bodyOf(result), "$.refreshToken");
      String expiresAt = JsonPath.read(bodyOf(result), "$.expiresAt");

      // RT·AT는 쿠키로 나가지 않는다(LD-3). /v1 공통 방문자 필터(FDH-305)의 yris_vid 쿠키와 X-Yris-Visitor-Id 헤더는 실리는데,
      // 둘 다 방문자 번호라 토큰 값이 없다.
      assertThat(cookie(result, AuthCookies.REFRESH_TOKEN)).isNull();
      assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
          .allSatisfy(
              header -> assertThat(header).startsWith("yris_vid=").doesNotContain(refreshToken));
      assertThat(result.getResponse().getHeader(YrisHeaders.VISITOR_ID))
          .doesNotContain(refreshToken);

      // 회원 RT와 같은 키 — 회원 RT를 검증하는 그 검증기가 받아들인다.
      RefreshTokenProvider verifier = new RefreshTokenProvider(tokenProperties, Clock.systemUTC());
      assertThat(verifier.verify(refreshToken))
          .get()
          .extracting(RefreshTokenClaims::uid)
          .isEqualTo(systemUid);
      JWTClaimsSet claims = SignedJWT.parse(refreshToken).getJWTClaimsSet();
      assertThat(claims.getSubject()).isEqualTo(systemUid.toString());
      assertThat(claims.getJWTID()).isNotBlank();
      assertThat(
              Duration.between(
                  claims.getIssueTime().toInstant(), claims.getExpirationTime().toInstant()))
          .isEqualTo(tokenProperties.refreshTokenTtl());
      // 응답 시각은 JWT exp와 같은 초이고 소수가 없다.
      assertThat(expiresAt)
          .isEqualTo(claims.getExpirationTime().toInstant().toString())
          .doesNotContain(".");
    }

    @Test
    @DisplayName("FDH-339 케이스 2 — 같은 계정으로 두 번 부르면 둘 다 200이고 jti가 다르다")
    void issuesFreshTokenEveryTime() throws ParseException {
      String first = firstRefreshToken();
      String second = firstRefreshToken();

      assertThat(SignedJWT.parse(first).getJWTClaimsSet().getJWTID())
          .isNotEqualTo(SignedJWT.parse(second).getJWTClaimsSet().getJWTID());
    }

    @Test
    @DisplayName("FDH-339 케이스 3 — 없는 계정·회원·지운 시스템 계정은 같은 404이고 발급하지 않으며 사유는 로그에만 남는다")
    void rejectsThreeReasonsAlike() {
      UUID missing = UUID.randomUUID();
      UUID member = data.uidOf(data.activeMember("google-sub-member"));
      UUID deleted = deletedSystemAccount();

      try (CapturedLogs logs = CapturedLogs.of(SystemAccountTokenService.class)) {
        List<MvcTestResult> results = List.of(issue(missing), issue(member), issue(deleted));

        List<Map<String, Object>> bodies =
            results.stream()
                .map(
                    result -> {
                      assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
                      assertThat(result)
                          .bodyJson()
                          .extractingPath("$.type")
                          .isEqualTo("system-account-not-found");
                      return bodyWithoutInstance(result);
                    })
                .toList();
        assertThat(bodies).allSatisfy(body -> assertThat(body).isEqualTo(bodies.getFirst()));
        assertThat(bodies.getFirst())
            .containsEntry("title", "Not Found")
            .containsEntry("status", 404)
            .containsEntry("detail", "시스템 계정을 찾을 수 없습니다.");

        assertThat(logs.infos())
            .containsExactly(
                "auth.system-account.refresh-token rejected uid=%s reason=not_found"
                    .formatted(missing),
                "auth.system-account.refresh-token rejected uid=%s reason=member".formatted(member),
                "auth.system-account.refresh-token rejected uid=%s reason=deleted"
                    .formatted(deleted));
      }
      then(refreshTokenProvider).should(never()).issue(any());
    }
  }

  @Nested
  @DisplayName("첫 RT로 세션 갱신")
  class Refresh {

    @Test
    @DisplayName("FDH-339 케이스 6 — 동의 판정 없이 kind=SYSTEM AT와 회전 RT를 준다")
    void refreshesWithoutConsentEvaluation() throws ParseException {
      String firstRefreshToken = firstRefreshToken();

      MvcTestResult result = refresh(firstRefreshToken);

      assertThat(result).hasStatusOk();
      Map<String, Object> claims = accessTokenClaims(result);
      assertThat(claims).containsOnlyKeys("sub", "iat", "exp", "kind");
      assertThat(claims.get("kind")).isEqualTo("SYSTEM");
      assertThat(claims.get("sub")).isEqualTo(systemUid.toString());
      assertThat(cookieValue(result, AuthCookies.REFRESH_TOKEN))
          .isNotBlank()
          .isNotEqualTo(firstRefreshToken);
      then(policyService).should(never()).evaluateConsent(any());
    }

    @Test
    @DisplayName("FDH-339 케이스 7 — 갱신에 쓴 첫 RT는 다시 못 쓰고 회전된 RT로는 이어진다")
    void rotatesFirstRefreshToken() {
      String firstRefreshToken = firstRefreshToken();
      String rotated = cookieValue(refresh(firstRefreshToken), AuthCookies.REFRESH_TOKEN);

      assertThat(refresh(firstRefreshToken))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("refresh-rejected");
      assertThat(refresh(rotated)).hasStatusOk();
    }

    @Test
    @DisplayName("FDH-339 케이스 8 — 정책 새 버전이 나와도 200이고 재동의 티켓이 없다")
    void ignoresPolicyRevision() throws ParseException {
      String firstRefreshToken = firstRefreshToken();
      data.revise(AuthTestData.TERMS, 2);

      MvcTestResult result = refresh(firstRefreshToken);

      assertThat(result).hasStatusOk();
      assertThat(accessTokenClaims(result).get("kind")).isEqualTo("SYSTEM");
      assertThat(cookieValue(result, AuthCookies.TICKET)).isNull();
    }

    @Test
    @DisplayName("FDH-339 케이스 12 — 첫 RT를 받은 뒤 계정이 지워지면 갱신은 401이고 동의 판정까지 가지 않는다")
    void rejectsDeletedSystemAccount() {
      String firstRefreshToken = firstRefreshToken();
      data.deleteSystemAccount(systemId);

      assertThat(refresh(firstRefreshToken))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("refresh-rejected");
      then(policyService).should(never()).evaluateConsent(any());
    }
  }

  @Test
  @DisplayName("FDH-339 케이스 20 — 발급·거절·갱신 동안 출력에 첫 RT·회전 RT·AT 원문이 없고 발급 INFO 한 줄에 계정 uid가 있다")
  void neverPrintsTokens(CapturedOutput output) {
    // 케이스 1
    String firstRefreshToken = firstRefreshToken();
    // 케이스 3
    issue(UUID.randomUUID());
    issue(data.uidOf(data.activeMember("google-sub-member")));
    issue(deletedSystemAccount());
    // 케이스 6
    MvcTestResult refreshed = refresh(firstRefreshToken);
    String accessToken = JsonPath.read(bodyOf(refreshed), "$.accessToken");
    String rotated = cookieValue(refreshed, AuthCookies.REFRESH_TOKEN);

    String all = output.getAll();
    assertThat(all)
        .doesNotContain(firstRefreshToken)
        .doesNotContain(rotated)
        .doesNotContain(accessToken);
    assertThat(all.lines().filter(line -> line.contains(ISSUED_LOG)).toList())
        .singleElement()
        .asString()
        .contains(systemUid.toString());
  }

  private MvcTestResult issue(UUID uid) {
    return mvc.post().uri(PATH, uid.toString()).with(onInternalPort()).exchange();
  }

  private String firstRefreshToken() {
    MvcTestResult result = issue(systemUid);
    assertThat(result).hasStatusOk();
    return JsonPath.read(bodyOf(result), "$.refreshToken");
  }

  /** 지운 시스템 계정 하나 — S와 다른 닉네임으로 심고 곧바로 지운다. */
  private UUID deletedSystemAccount() {
    long deletedId = data.systemAccount("지운봇");
    data.deleteSystemAccount(deletedId);
    return data.uidOf(deletedId);
  }

  private Map<String, Object> bodyWithoutInstance(MvcTestResult result) {
    Map<String, Object> body = new LinkedHashMap<>(JsonPath.read(bodyOf(result), "$"));
    assertThat(body.remove("instance")).isEqualTo(result.getRequest().getRequestURI());
    return body;
  }

  private Map<String, Object> accessTokenClaims(MvcTestResult result) throws ParseException {
    String accessToken = JsonPath.read(bodyOf(result), "$.accessToken");
    return SignedJWT.parse(accessToken).getJWTClaimsSet().getClaims();
  }

  private static RequestPostProcessor onInternalPort() {
    return request -> {
      request.setLocalPort(INTERNAL_PORT);
      return request;
    };
  }
}
