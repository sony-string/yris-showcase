package com.yris.core.support;

import com.jayway.jsonpath.JsonPath;
import com.yris.core.common.security.AuthCookies;
import com.yris.core.common.token.TokenProperties;
import com.yris.core.testsupport.PostgresSpringBootTest;
import jakarta.servlet.http.Cookie;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 인증 통합 테스트의 공통 배선 — 실 PostgreSQL + Redis + Google 스텁 (D-08 · SPEC §6).
 *
 * <p>OAuth 시작·콜백을 실제로 태워 티켓·RT를 얻는 헬퍼를 둔다. 토큰을 코드로 직접 만들어 주입하지 않는 것은 의도다 — 케이스가 검증하려는 것이 대부분 "그 값이
 * 어떤 경로로 발급됐는가"이기 때문이다.
 *
 * <p>DB와 Redis는 둘 다 {@link com.yris.core.TestcontainersConfiguration}이 공급한다({@link
 * PostgresSpringBootTest}가 그 설정을 딸고 온다) — 로컬에 뜬 서버를 전제하지 않는다. Redis가 실물이어야 하는 이유는 <b>fail-open이 검증을
 * 삼키기</b> 때문이다: RT 블랙리스트는 Redis 장애 시 통과시키므로, 컨테이너 없이 돌리면 "회전된 구 RT 재사용은 거부된다"(케이스 15)가 검증 없이 초록이
 * 된다.
 *
 * <p>자산 base는 이 앱의 필수 배포 설정이라(비면 {@code AssetProperties} 검증에서 부팅이 깨진다) 컨텍스트를 띄우는 테스트가 값을 공급해야 한다.
 * 값을 이 한 곳에 모으는 것은 컨텍스트 캐시 키 때문이다 — 하위 클래스마다 손으로 같은 값을 적으면 한 곳만 어긋나도 조용히 앱이 두 번 부팅된다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@Import(DynamoDbTestcontainersConfiguration.class)
@TestPropertySource(
    properties = {
      "yris.asset.base-url=https://cdn.test.example",
      "yris.dynamodb.guide-table-name=" + DynamoDbTestcontainersConfiguration.GUIDE_TABLE
    })
public abstract class AuthIntegrationTestSupport {

  protected static final String STATE = "test-oauth-state-value";
  protected static final String CALLBACK = "/auth/oauth/google/callback";

  /** 가입 최소 프로필 — 생년월일만 있으면 가입이 성립한다(FR-18 · SC-8). */
  protected static final String MINIMAL_PROFILE = "{\"birthDate\":\"2001-04-16\"}";

  @Autowired protected MockMvcTester mvc;
  @Autowired protected JdbcTemplate jdbcTemplate;
  @Autowired protected TokenProperties tokenProperties;

  protected AuthTestData data;

  /** 착지 URL을 검증하는 케이스가 있으므로 개발자 로컬 {@code .env}에 흔들리지 않게 값을 고정한다. */
  protected static final String WEB_BASE_URL = "http://localhost:5173";

  @DynamicPropertySource
  static void googleStub(DynamicPropertyRegistry registry) {
    GoogleOAuthStub.register(registry);
    SlackWebhookStub.registerSignup(registry);
    registry.add("yris.auth.oauth.web-base-url", () -> WEB_BASE_URL);
  }

  @BeforeEach
  void prepareData() {
    data = new AuthTestData(jdbcTemplate);
    data.repairConsentInsert();
    data.clean();
    data.seedRequiredPolicies();
    GoogleOAuthStub.reset();
  }

  /** OAuth 콜백을 정상 경로로 태운다 — {@code state} 쿠키와 쿼리를 맞춰 보낸다. */
  protected MvcTestResult callback() {
    return mvc.get()
        .uri(CALLBACK)
        .param("code", "stub-authorization-code")
        .param("state", STATE)
        .cookie(new Cookie(AuthCookies.OAUTH_STATE, STATE))
        .exchange();
  }

  /** 신규 계정 분기(ⓑ)를 태워 가입 티켓을 얻는다. */
  protected String signupTicket() {
    return cookieValue(callback(), AuthCookies.TICKET);
  }

  /** 가입 — 프로필은 생년월일만 담은 최소 본문이다(선택 항목 미입력이 가입을 막지 않는다 — SC-8). */
  protected MvcTestResult signup(String ticket, String... slugVersions) {
    return signupWithProfile(ticket, MINIMAL_PROFILE, slugVersions);
  }

  /**
   * 가입 — 프로필 JSON을 직접 지정한다.
   *
   * @param profileJson {@code null}이면 {@code profile} 필드 자체를 빼고 보낸다(케이스 38의 400 경로)
   */
  protected MvcTestResult signupWithProfile(
      String ticket, String profileJson, String... slugVersions) {
    return signupWithLanguage(ticket, profileJson, null, slugVersions);
  }

  /**
   * 가입 — {@code Accept-Language}까지 지정한다.
   *
   * <p>헤더가 발급 이름의 언어와 프로필 국가의 원천이다 — 그 둘을 보는 케이스는 헤더를 직접 실어야 한다.
   */
  protected MvcTestResult signupWithLanguage(
      String ticket, String profileJson, String acceptLanguage, String... slugVersions) {
    return submit(
        "/auth/signup", ticket, null, signupBody(profileJson, slugVersions), acceptLanguage);
  }

  /** 재동의 — 개정분 동의만 담는다. 프로필은 이 계약에 없다(ARCH §5). */
  protected MvcTestResult reconsent(String ticket, String refreshToken, String... slugVersions) {
    return submit("/auth/reconsent", ticket, refreshToken, consentsBody(slugVersions), null);
  }

  private MvcTestResult submit(
      String uri, String ticket, String refreshToken, String body, String acceptLanguage) {
    MockMvcTester.MockMvcRequestBuilder request =
        mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body);
    if (ticket != null) {
      request = request.cookie(new Cookie(AuthCookies.TICKET, ticket));
    }
    if (refreshToken != null) {
      request = request.cookie(new Cookie(AuthCookies.REFRESH_TOKEN, refreshToken));
    }
    if (acceptLanguage != null) {
      request = request.header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
    }
    return request.exchange();
  }

  /** 가입까지 끝내고 세션(RT)을 얻는다 — 세션 케이스들의 출발점이다. */
  protected String registeredSession() {
    MvcTestResult result = signup(signupTicket(), "privacy-policy=1", "terms=1");
    return cookieValue(result, AuthCookies.REFRESH_TOKEN);
  }

  protected MvcTestResult refresh(String refreshToken) {
    MockMvcTester.MockMvcRequestBuilder request = mvc.post().uri("/auth/refresh");
    if (refreshToken != null) {
      request = request.cookie(new Cookie(AuthCookies.REFRESH_TOKEN, refreshToken));
    }
    return request.exchange();
  }

  /**
   * {@code {"consents":[{"policySlug":"terms","version":1}]}} 형태를 만든다.
   *
   * <p>{@code lang} 필드가 없는 것은 계약이다 — 동의 이력에 표시 언어를 기록하지 않는다(ARCH §4 ⑦ · 2026-07-25 개정).
   */
  protected String consentsBody(String... slugVersions) {
    String consents =
        Arrays.stream(slugVersions)
            .map(
                entry -> {
                  String[] parts = entry.split("=");
                  return "{\"policySlug\":\"%s\",\"version\":%s}".formatted(parts[0], parts[1]);
                })
            .collect(Collectors.joining(","));
    return "{\"consents\":[%s]}".formatted(consents);
  }

  /** 가입 본문 = 동의 + 프로필(FR-18). {@code profileJson}이 null이면 프로필 없이 보낸다. */
  protected String signupBody(String profileJson, String... slugVersions) {
    String consents = consentsBody(slugVersions);
    if (profileJson == null) {
      return consents;
    }
    return consents.substring(0, consents.length() - 1) + ",\"profile\":%s}".formatted(profileJson);
  }

  protected String cookieValue(MvcTestResult result, String name) {
    Cookie cookie = result.getResponse().getCookie(name);
    return cookie == null ? null : cookie.getValue();
  }

  protected Cookie cookie(MvcTestResult result, String name) {
    return result.getResponse().getCookie(name);
  }

  protected String location(MvcTestResult result) {
    return result.getResponse().getHeader("Location");
  }

  /**
   * 세션 갱신을 태워 AT를 받는다.
   *
   * <p>회전된 RT를 함께 돌려주는 것이 요점이다 — refresh는 RT를 회전시키므로, AT를 받은 뒤 옛 RT를 계속 쓰면 그다음 요청이 {@code
   * refresh-rejected}로 떨어진다.
   */
  protected Session authenticate(String refreshToken) {
    MvcTestResult result = refresh(refreshToken);
    return new Session(
        JsonPath.read(bodyOf(result), "$.accessToken"),
        cookieValue(result, AuthCookies.REFRESH_TOKEN));
  }

  protected String bodyOf(MvcTestResult result) {
    MockHttpServletResponse response = result.getResponse();
    response.setCharacterEncoding(StandardCharsets.UTF_8);
    try {
      return response.getContentAsString();
    } catch (UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** 로그인 상태 한 벌 — AT는 헤더로, RT는 쿠키로 간다. */
  public record Session(String accessToken, String refreshToken) {}
}
