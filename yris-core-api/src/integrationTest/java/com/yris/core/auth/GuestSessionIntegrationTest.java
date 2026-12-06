package com.yris.core.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.SignedJWT;
import com.yris.core.auth.service.GuestSessionService;
import com.yris.core.common.exception.RateLimitedException;
import com.yris.core.common.security.AuthCookies;
import com.yris.core.common.token.AccessTokenProvider;
import com.yris.core.common.token.GuestClaims;
import com.yris.core.common.token.GuestTokenProperties;
import com.yris.core.common.token.GuestTokenProvider;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.GoogleOAuthStub;
import com.yris.core.testsupport.CapturedLogs;
import jakarta.servlet.http.Cookie;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 비회원 토큰 {@code POST /auth/guest} — 새로 만들기·다시 받기·회원 세션과의 격리·발급 제한·운영 기록. */
class GuestSessionIntegrationTest extends AuthIntegrationTestSupport {

  private static final String GUEST_URI = "/auth/guest";
  private static final String AGE_CONFIRMED = "{\"ageConfirmed\":true}";

  /** 문서용 공인 대역(TEST-NET-3) — IP 해석기가 사설 주소로 건너뛰지 않는다. */
  private static final String CLIENT_IP = "203.0.113.7";

  private static final String USER_AGENT = "Mozilla/5.0 (guest-session-it)";
  private static final long FOURTEEN_DAYS_SECONDS = Duration.ofDays(14).toSeconds();

  @Autowired private StringRedisTemplate redisTemplate;
  @Autowired private GuestTokenProvider guestTokenProvider;
  @Autowired private GuestTokenProperties guestTokenProperties;

  @BeforeEach
  void resetRateLimit() {
    // 버킷은 DB 밖 Redis 상태라 정리 헬퍼가 닿지 않는다 — 앞 테스트의 발급 횟수가 뒤 테스트의 한도를 먹지 않게 지운다.
    Set<String> buckets = redisTemplate.keys("rl:*");
    if (!buckets.isEmpty()) {
      redisTemplate.delete(buckets);
    }
  }

  @Nested
  @DisplayName("새 비회원")
  class Create {

    @Test
    @DisplayName("쿠키도 나이 확인도 없으면 400 age-confirmation-required이고 쿠키를 심지 않는다")
    void requiresAgeConfirmation() {
      MvcTestResult result = guest(null, null);

      assertThat(result)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("age-confirmation-required");
      assertThat(cookie(result, AuthCookies.GUEST)).isNull();
    }

    @Test
    @DisplayName("ageConfirmed가 false여도 400이다")
    void rejectsFalseConfirmation() {
      assertThat(guest(null, "{\"ageConfirmed\":false}"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("age-confirmation-required");
    }

    @Test
    @DisplayName("나이 확인이 있으면 kind=GUEST·이름·6자리 코드를 실은 AT를 준다")
    void issuesGuestAccessToken() {
      MvcTestResult result = guest(null, AGE_CONFIRMED);

      assertThat(result).hasStatusOk();
      Map<String, Object> claims = claimsOf(accessTokenOf(result));
      assertThat(claims)
          .containsOnlyKeys("sub", "iat", "exp", "kind", "nickname", "nicknameCode")
          .containsEntry("kind", "GUEST");
      assertThat(UUID.fromString((String) claims.get("sub")).version()).isEqualTo(7);
      assertThat((String) claims.get("nickname")).isNotBlank();
      assertThat((String) claims.get("nicknameCode")).matches("\\d{6}");
    }

    @Test
    @DisplayName("쿠키 yris_grt는 회원 RT와 같은 속성에 Max-Age 14일이고 AT와 같은 비회원을 싣는다")
    void setsGuestCookie() {
      MvcTestResult result = guest(null, AGE_CONFIRMED);

      assertThat(setCookieOf(result, AuthCookies.GUEST))
          .contains("Path=/auth", "Max-Age=" + FOURTEEN_DAYS_SECONDS, "HttpOnly", "SameSite=Lax");
      Map<String, Object> claims = claimsOf(accessTokenOf(result));
      assertThat(guestTokenProvider.verify(cookieValue(result, AuthCookies.GUEST)))
          .contains(
              new GuestClaims(
                  UUID.fromString((String) claims.get("sub")),
                  (String) claims.get("nickname"),
                  (String) claims.get("nicknameCode")));
    }

    @Test
    @DisplayName("이름은 Accept-Language를 따른다 — 한국어면 한글 이름이다")
    void namesInRequestLanguage() {
      String korean = nicknameOf(guestWithLanguage("ko-KR,ko;q=0.9"));
      String english = nicknameOf(guestWithLanguage("en-US"));

      assertThat(korean).containsPattern("[가-힣]");
      assertThat(english).doesNotContainPattern("[가-힣]");
    }

    @Test
    @DisplayName("users 행을 만들지 않는다")
    void createsNoUserRow() {
      Integer before = jdbcTemplate.queryForObject("SELECT count(*) FROM users", Integer.class);

      guest(null, AGE_CONFIRMED);

      assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM users", Integer.class))
          .isEqualTo(before);
    }
  }

  @Nested
  @DisplayName("다시 받기")
  class Reissue {

    @Test
    @DisplayName("살아 있는 쿠키면 본문 없이도 같은 번호·이름·코드로 AT를 준다")
    void keepsSameGuest() {
      MvcTestResult first = guest(null, AGE_CONFIRMED);

      MvcTestResult second = guest(cookieValue(first, AuthCookies.GUEST), null);

      assertThat(second).hasStatusOk();
      Map<String, Object> before = claimsOf(accessTokenOf(first));
      Map<String, Object> after = claimsOf(accessTokenOf(second));
      for (String claim : List.of("sub", "nickname", "nicknameCode")) {
        assertThat(after.get(claim)).as(claim).isEqualTo(before.get(claim));
      }
    }

    @Test
    @DisplayName("쿠키 만료를 지금부터 14일로 다시 늘린다")
    void extendsCookieLifetime() {
      // 10일 전에 받은 쿠키 — 남은 수명이 나흘이다.
      Clock tenDaysAgo = Clock.offset(Clock.systemUTC(), Duration.ofDays(-10));
      GuestTokenProvider past =
          new GuestTokenProvider(tokenProperties, guestTokenProperties, tenDaysAgo);
      String oldCookie = past.issue(new GuestClaims(UUID.randomUUID(), "졸린고양이", "004213"));

      MvcTestResult result = guest(oldCookie, null);

      assertThat(setCookieOf(result, AuthCookies.GUEST))
          .contains("Max-Age=" + FOURTEEN_DAYS_SECONDS);
      Date renewed = (Date) claimsOf(cookieValue(result, AuthCookies.GUEST)).get("exp");
      assertThat(renewed.toInstant())
          .isAfter(Instant.now().plus(Duration.ofDays(13)))
          .isAfter(((Date) claimsOf(oldCookie).get("exp")).toInstant().plus(Duration.ofDays(9)));
    }

    @Test
    @DisplayName("만료된 쿠키는 없는 것과 같다 — 나이 확인 없이는 400이다")
    void treatsExpiredCookieAsAbsent() {
      Clock longAgo = Clock.offset(Clock.systemUTC(), Duration.ofDays(-15));
      String expired =
          new GuestTokenProvider(tokenProperties, guestTokenProperties, longAgo)
              .issue(new GuestClaims(UUID.randomUUID(), "졸린고양이", "004213"));

      assertThat(guest(expired, null))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("age-confirmation-required");
    }
  }

  @Nested
  @DisplayName("회원 세션과의 격리")
  class MemberIsolation {

    @Test
    @DisplayName("비회원 쿠키 값을 회원 재발급 쿠키에 넣으면 refresh-rejected다")
    void refreshRejectsGuestCookie() {
      String guestCookie = cookieValue(guest(null, AGE_CONFIRMED), AuthCookies.GUEST);

      assertThat(refresh(guestCookie))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("refresh-rejected");
    }

    @Test
    @DisplayName("회원 RT를 비회원 쿠키에 넣어도 같은 사람으로 다시 받지 못한다")
    void guestRejectsMemberRefreshToken() {
      String refreshToken = registeredSession();

      assertThat(guest(refreshToken, null))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("age-confirmation-required");
    }

    @Test
    @DisplayName("두 쿠키가 함께 실려도 회원 재발급은 회원 RT로만 답하고 비회원 쿠키를 건드리지 않는다")
    void refreshWithBothCookiesUsesMemberOnly() {
      String refreshToken = registeredSession();
      String guestCookie = cookieValue(guest(null, AGE_CONFIRMED), AuthCookies.GUEST);

      MvcTestResult result =
          mvc.post()
              .uri("/auth/refresh")
              .cookie(
                  new Cookie(AuthCookies.REFRESH_TOKEN, refreshToken),
                  new Cookie(AuthCookies.GUEST, guestCookie))
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(claimsOf(accessTokenOf(result))).doesNotContainKey("kind");
      assertThat(cookie(result, AuthCookies.GUEST)).isNull();
    }

    @Test
    @DisplayName("두 쿠키가 함께 실려도 비회원 발급은 비회원 쿠키로만 답하고 회원 RT를 돌리지 않는다")
    void guestWithBothCookiesUsesGuestOnly() {
      String refreshToken = registeredSession();
      MvcTestResult first = guest(null, AGE_CONFIRMED);
      String guestSub = (String) claimsOf(accessTokenOf(first)).get("sub");

      MvcTestResult result =
          mvc.post()
              .uri(GUEST_URI)
              .cookie(
                  new Cookie(AuthCookies.REFRESH_TOKEN, refreshToken),
                  new Cookie(AuthCookies.GUEST, cookieValue(first, AuthCookies.GUEST)))
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(claimsOf(accessTokenOf(result))).containsEntry("sub", guestSub);
      assertThat(cookie(result, AuthCookies.REFRESH_TOKEN)).isNull();
      // 회원 RT는 회전되지 않았다 — 그대로 다시 쓸 수 있다.
      assertThat(refresh(refreshToken)).hasStatusOk();
    }

    @Test
    @DisplayName("회원 쿠키만 있으면 비회원 경로는 그 쿠키를 읽지 않는다")
    void guestIgnoresMemberCookie() {
      String refreshToken = registeredSession();

      MvcTestResult result =
          mvc.post()
              .uri(GUEST_URI)
              .cookie(new Cookie(AuthCookies.REFRESH_TOKEN, refreshToken))
              .exchange();

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(cookie(result, AuthCookies.REFRESH_TOKEN)).isNull();
    }

    @Test
    @DisplayName("회원 로그아웃·재발급은 비회원 쿠키를 건드리지 않는다")
    void memberSessionLeavesGuestCookie() {
      String refreshToken = registeredSession();

      MvcTestResult refreshed = refresh(refreshToken);
      MvcTestResult loggedOut =
          mvc.post()
              .uri("/auth/logout")
              .cookie(
                  new Cookie(
                      AuthCookies.REFRESH_TOKEN, cookieValue(refreshed, AuthCookies.REFRESH_TOKEN)))
              .exchange();

      assertThat(cookie(refreshed, AuthCookies.GUEST)).isNull();
      assertThat(loggedOut).hasStatus(HttpStatus.NO_CONTENT);
      assertThat(cookie(loggedOut, AuthCookies.GUEST)).isNull();
    }
  }

  @Nested
  @DisplayName("core 회원 API")
  class CoreMemberApi {

    @Test
    @DisplayName("비회원 AT는 회원 키로 서명되지 않는다 — 인증 선택 API(가이드)는 익명과 같은 답이다")
    void optionalAuthTreatsGuestAsAnonymous() {
      String accessToken = accessTokenOf(guest(null, AGE_CONFIRMED));

      MvcTestResult anonymous =
          mvc.get().uri("/v1/anime/999999/guide?lang=ko&season=1&episode=1").exchange();
      MvcTestResult withGuest =
          mvc.get()
              .uri("/v1/anime/999999/guide?lang=ko&season=1&episode=1")
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
              .exchange();

      assertThat(withGuest.getResponse().getStatus())
          .isEqualTo(anonymous.getResponse().getStatus())
          .isNotEqualTo(401);
      assertThat(bodyOf(withGuest)).isEqualTo(bodyOf(anonymous));
    }

    @Test
    @DisplayName("메인 부트스트랩은 비회원 AT를 실어도 200이다")
    void mainBootstrapAcceptsGuestToken() {
      String accessToken = accessTokenOf(guest(null, AGE_CONFIRMED));

      assertThat(
              mvc.get()
                  .uri("/v1/main?lang=ko")
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
          .hasStatusOk();
    }

    @Test
    @DisplayName("가입한 회원의 uid를 실어도 비회원 키로 서명했으면 회원 표시 조회가 401이다 — 키가 달라 막힌다")
    void guestKeyCannotActAsMember() {
      UUID memberUid = registeredMemberUid();
      String sameUidMemberToken =
          new AccessTokenProvider(tokenProperties, Clock.systemUTC()).issue(memberUid);
      String sameUidGuestToken =
          new AccessTokenProvider(tokenProperties, Clock.systemUTC())
              .issueGuest(new GuestClaims(memberUid, "졸린고양이", "004213"));

      // 대조군 — 같은 uid라도 회원 키 AT는 통과한다. 그러니 아래 401은 행이 없어서가 아니라 키 때문이다.
      assertThat(getMe(sameUidMemberToken)).hasStatusOk();
      assertThat(getMe(sameUidGuestToken))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }

    @Test
    @DisplayName("가입한 회원의 uid를 실은 비회원 AT로는 탈퇴도 401이다")
    void guestKeyCannotWithdrawMember() {
      UUID memberUid = registeredMemberUid();
      String sameUidGuestToken =
          new AccessTokenProvider(tokenProperties, Clock.systemUTC())
              .issueGuest(new GuestClaims(memberUid, "졸린고양이", "004213"));

      assertThat(
              mvc.delete()
                  .uri("/auth/me")
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + sameUidGuestToken))
          .hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(
              jdbcTemplate.queryForObject(
                  "select deleted_at is null from users where uid = ?", Boolean.class, memberUid))
          .isTrue();
    }

    @Test
    @DisplayName("가입한 회원의 uid를 실은 비회원 쿠키 값을 Bearer로 내밀어도 인증되지 않는다")
    void guestCookieIsNotBearer() {
      UUID memberUid = registeredMemberUid();
      String guestCookie = guestTokenProvider.issue(new GuestClaims(memberUid, "졸린고양이", "004213"));

      assertThat(getMe(guestCookie)).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    private UUID registeredMemberUid() {
      registeredSession();
      return data.uidOf(data.activeUserIdOf(GoogleOAuthStub.currentSub()));
    }

    private MvcTestResult getMe(String accessToken) {
      return mvc.get()
          .uri("/v1/users/me")
          .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
          .exchange();
    }
  }

  @Nested
  @DisplayName("발급 제한")
  class RateLimit {

    @Test
    @DisplayName("같은 IP의 새 비회원은 10번까지이고 11번째는 429 rate-limited와 Retry-After다")
    void limitsCreation() {
      for (int i = 0; i < 10; i++) {
        assertThat(guest(null, AGE_CONFIRMED)).as("만들기 %d번째", i + 1).hasStatusOk();
      }

      MvcTestResult blocked = guest(null, AGE_CONFIRMED);

      assertThat(blocked).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
      assertThat(blocked.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotBlank();
      // 경로 규칙 필터의 429와 글자 단위로 같은 본문이다 — instance(요청 경로)가 붙지 않는다.
      assertThat(bodyOf(blocked)).isEqualTo(RateLimitedException.PROBLEM_BODY);
    }

    @Test
    @DisplayName("X-Forwarded-For 첫 줄을 바꿔 보내도 같은 IP로 센다 — 11번째 만들기는 429다")
    void firstHeaderLineCannotDodgeLimit() {
      for (int i = 0; i < 11; i++) {
        MvcTestResult result =
            mvc.post()
                .uri(GUEST_URI)
                .header("X-Forwarded-For", "198.51.100." + (i + 1))
                .header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(AGE_CONFIRMED)
                .exchange();
        assertThat(result.getResponse().getStatus())
            .as("만들기 %d번째", i + 1)
            .isEqualTo(i < 10 ? 200 : 429);
      }
    }

    @Test
    @DisplayName("나이 확인 없는 400은 만들기 한도를 쓰지 않는다")
    void unconfirmedCallsDoNotConsumeCreation() {
      for (int i = 0; i < 20; i++) {
        guest(null, null);
      }

      assertThat(guest(null, AGE_CONFIRMED)).hasStatusOk();
    }

    @Test
    @DisplayName("다시 받기는 같은 IP에서 60번까지이고 61번째는 429다")
    void limitsReissue() {
      String guestCookie = cookieValue(guest(null, AGE_CONFIRMED), AuthCookies.GUEST);
      for (int i = 0; i < 60; i++) {
        assertThat(guest(guestCookie, null)).as("다시 받기 %d번째", i + 1).hasStatusOk();
      }

      assertThat(guest(guestCookie, null))
          .hasStatus(HttpStatus.TOO_MANY_REQUESTS)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("rate-limited");
    }
  }

  @Nested
  @DisplayName("운영 기록")
  class OperationLog {

    @Test
    @DisplayName("만들기·다시 받기마다 번호·접속 IP·User-Agent·새로 만들었는지를 한 줄로 남긴다")
    void logsEachIssuance() {
      try (CapturedLogs logs = CapturedLogs.of(GuestSessionService.class)) {
        MvcTestResult created = guest(null, AGE_CONFIRMED);
        guest(cookieValue(created, AuthCookies.GUEST), null);

        UUID guestId = UUID.fromString((String) claimsOf(accessTokenOf(created)).get("sub"));
        assertThat(logs.infoFields())
            .containsExactly(
                Map.of(
                    "message", "auth.guest.session",
                    "created", true,
                    "guestId", guestId,
                    "clientIp", CLIENT_IP,
                    "userAgent", USER_AGENT),
                Map.of(
                    "message", "auth.guest.session",
                    "created", false,
                    "guestId", guestId,
                    "clientIp", CLIENT_IP,
                    "userAgent", USER_AGENT));
      }
    }
  }

  private MvcTestResult guest(String guestCookie, String body) {
    MockMvcTester.MockMvcRequestBuilder request =
        mvc.post()
            .uri(GUEST_URI)
            .header("X-Forwarded-For", CLIENT_IP)
            .header(HttpHeaders.USER_AGENT, USER_AGENT);
    if (guestCookie != null) {
      request = request.cookie(new Cookie(AuthCookies.GUEST, guestCookie));
    }
    if (body != null) {
      request = request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
    return request.exchange();
  }

  private MvcTestResult guestWithLanguage(String acceptLanguage) {
    return mvc.post()
        .uri(GUEST_URI)
        .header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage)
        .contentType(MediaType.APPLICATION_JSON)
        .content(AGE_CONFIRMED)
        .exchange();
  }

  private String accessTokenOf(MvcTestResult result) {
    return JsonPath.read(bodyOf(result), "$.accessToken");
  }

  private String nicknameOf(MvcTestResult result) {
    return (String) claimsOf(accessTokenOf(result)).get("nickname");
  }

  private static String setCookieOf(MvcTestResult result, String name) {
    return result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
        .filter(header -> header.startsWith(name + "="))
        .findFirst()
        .orElseThrow(() -> new AssertionError(name + " Set-Cookie가 없다"));
  }

  private static Map<String, Object> claimsOf(String token) {
    try {
      return SignedJWT.parse(token).getJWTClaimsSet().getClaims();
    } catch (ParseException e) {
      throw new IllegalStateException(e);
    }
  }
}
