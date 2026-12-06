package com.yris.core.common;

import static com.yris.core.support.RawHttp.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.core.DatabaseCleaner;
import com.yris.core.TestcontainersConfiguration;
import com.yris.core.auth.service.SystemAccountTokenService;
import com.yris.core.support.AuthTestData;
import com.yris.core.support.DynamoDbTestcontainersConfiguration;
import com.yris.core.support.RawHttp.RawResponse;
import com.yris.core.users.dto.interdomain.command.IssueGuestIdentityCommand;
import com.yris.core.users.service.UserProfileService;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.TestSocketUtils;

/**
 * 내부 포트 가드를 실제 두 커넥터로 — 공개 포트로는 내부 API가 없는 경로와 구별되지 않고, 내부 포트로는 내부 API만 열린다.
 *
 * <p>요청은 원문 요청 줄을 소켓에 직접 쓴다. HTTP 클라이언트는 경로를 정규화하거나({@code %69} 해석·점 조각 정리) {@code Host}를 스스로 채워,
 * 막아야 할 변형이 서버에 닿기 전에 사라진다.
 *
 * <p>「없는 경로와 같은 404」는 두 겹으로 본다. 본문을 문자 그대로 고정하고, 같은 모양의 등록되지 않은 경로({@code /v9/…})가 정적 리소스 처리기에서 받는
 * 404와 버전 조각만 빼고 같은지 대조한다 — 가드가 없을 때 같은 요청이 받을 응답과 바이트 단위로 같아야 응답만으로 내부 경로의 존재를 알 수 없다.
 *
 * <p>두 커넥터가 실제로 뜨는 컨텍스트라 요청 스레드 지표도 여기서 본다({@link RequestThreadMetrics}) — 따로 클래스를 두면 컨텍스트를 하나 더
 * 띄운다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, DynamoDbTestcontainersConfiguration.class})
@TestPropertySource(
    properties = {
      "yris.asset.base-url=https://cdn.test.example",
      "yris.dynamodb.guide-table-name=" + DynamoDbTestcontainersConfiguration.GUIDE_TABLE
    })
class InternalPortGuardIntegrationTest {

  private static final int INTERNAL_PORT = TestSocketUtils.findAvailableTcpPort();

  private static final String PROFILES = "/v1/internal/users/profiles";

  private static final String GUEST_NICKNAMES = "/v1/internal/guest-nicknames";

  private static final String SYSTEM_ACCOUNT_TOKENS =
      "/v1/internal/system-accounts/%s/refresh-tokens";

  @DynamicPropertySource
  static void internalPort(DynamicPropertyRegistry registry) {
    registry.add("yris.internal-api.port", () -> INTERNAL_PORT);
  }

  @LocalServerPort private int publicPort;

  @Autowired private MeterRegistry meters;

  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private DatabaseCleaner databaseCleaner;

  @MockitoSpyBean private UserProfileService userProfileService;

  @MockitoSpyBean private SystemAccountTokenService systemAccountTokenService;

  private String activeUid;

  /** 활성 시스템 계정 S의 첫 RT 경로 — SPEC-FDH-336-core-be 케이스 5. */
  private String systemAccountTokensPath;

  @BeforeEach
  void seedActiveUser() {
    AuthTestData data = new AuthTestData(jdbcTemplate);
    long userId = data.user("활성");
    activeUid = data.userRow(userId).get("uid").toString();
    systemAccountTokensPath =
        SYSTEM_ACCOUNT_TOKENS.formatted(data.uidOf(data.systemAccount("진격봇")));
  }

  @AfterEach
  void clean() {
    databaseCleaner.clear();
  }

  @Nested
  @DisplayName("공개 포트")
  class PublicPort {

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("com.yris.core.common.InternalPortGuardIntegrationTest#pathVariants")
    @DisplayName("경로 표기를 바꿔도 내부 API는 없는 경로와 같은 404이고 핸들러가 돌지 않는다")
    void hidesInternalApiUnderAnyPathSpelling(String rawPath, String resourcePath)
        throws IOException {
      RawResponse response = send(publicPort, "GET " + rawPath + "?ids=" + activeUid);

      assertNotFoundBody(response, resourcePath, rawPath);
      assertMatchesUnmappedPath(response, rawPath);
      then(userProfileService).should(never()).findDisplayNames(any());
    }

    @Test
    @DisplayName("Host 헤더로 내부 포트를 사칭해도 404다")
    void ignoresForgedHost() throws IOException {
      RawResponse response =
          send(
              publicPort,
              "GET " + PROFILES + "?ids=" + activeUid,
              "Host: localhost:" + INTERNAL_PORT);

      assertNotFoundBody(response, "v1/internal/users/profiles", PROFILES);
      then(userProfileService).should(never()).findDisplayNames(any());
    }

    @Test
    @DisplayName("전달 헤더로 내부 포트를 사칭해도 404다")
    void ignoresForwardedHeaders() throws IOException {
      RawResponse response =
          send(
              publicPort,
              "GET " + PROFILES + "?ids=" + activeUid,
              "X-Forwarded-Proto: http",
              "X-Forwarded-Port: " + INTERNAL_PORT);

      assertNotFoundBody(response, "v1/internal/users/profiles", PROFILES);
      then(userProfileService).should(never()).findDisplayNames(any());
    }

    @Test
    @DisplayName("HEAD는 본문 없는 404다")
    void answersHeadWithBodilessNotFound() throws IOException {
      RawResponse response = send(publicPort, "HEAD " + PROFILES + "?ids=" + activeUid);

      assertThat(response.status()).isEqualTo(404);
      assertThat(response.body()).isEmpty();
      then(userProfileService).should(never()).findDisplayNames(any());
    }

    @Test
    @DisplayName("GET 이외 메서드는 405로 끝나고 핸들러가 돌지 않는다")
    void answersOtherMethodWithMethodNotAllowed() throws IOException {
      RawResponse response = send(publicPort, "POST " + PROFILES, "Content-Length: 0");

      assertThat(response.status()).isEqualTo(405);
      then(userProfileService).should(never()).findDisplayNames(any());
    }

    @Test
    @DisplayName("프리플라이트가 아닌 OPTIONS는 200과 Allow 헤더이고 핸들러가 돌지 않는다")
    void answersPlainOptionsWithAllow() throws IOException {
      RawResponse response = send(publicPort, "OPTIONS " + PROFILES);

      assertThat(response.status()).isEqualTo(200);
      assertThat(response.headers()).containsKey("allow");
      then(userProfileService).should(never()).findDisplayNames(any());
    }

    @Test
    @DisplayName(
        "FDH-339 케이스 5 ① — 시스템 계정 첫 RT 경로에 온 POST는 없는 경로와 같은 404이고 type 칸이 없으며 서비스가 돌지 않는다")
    void hidesSystemAccountTokenPath() throws IOException {
      RawResponse response =
          send(publicPort, "POST " + systemAccountTokensPath, "Content-Length: 0");

      // 배포 순서를 어겨 경로가 없을 때와 같은 본문이다 — 어드민은 type이 없는 404를 503 upstream-unavailable로 분류한다(SPEC §8).
      assertNotFoundBody(response, systemAccountTokensPath.substring(1), systemAccountTokensPath);
      assertThat(response.bodyText()).doesNotContain("\"type\"");
      then(systemAccountTokenService).should(never()).issue(any());
    }

    @Test
    @DisplayName("비회원 방 이름 발급 경로에 온 POST는 없는 경로와 같은 404이고 서비스가 돌지 않는다")
    void hidesGuestNicknamePath() throws IOException {
      RawResponse response = send(publicPort, "POST " + GUEST_NICKNAMES, "Content-Length: 0");

      assertNotFoundBody(response, GUEST_NICKNAMES.substring(1), GUEST_NICKNAMES);
      then(userProfileService).should(never()).issueGuestNickname(any());
    }

    @Test
    @DisplayName("로드밸런서 헬스체크는 그대로 200이다")
    void keepsHealthCheck() throws IOException {
      assertThat(send(publicPort, "GET /actuator/health").status()).isEqualTo(200);
    }
  }

  @Nested
  @DisplayName("내부 포트")
  class InternalPort {

    @Test
    @DisplayName("내부 API는 200이다")
    void servesInternalApi() throws IOException {
      RawResponse response = send(INTERNAL_PORT, "GET " + PROFILES + "?ids=" + activeUid);

      assertThat(response.status()).isEqualTo(200);
      assertThat(response.bodyText()).contains("\"userId\":\"" + activeUid + "\"");
    }

    @Test
    @DisplayName("비회원 방 이름은 내부 포트로 200이고 Accept-Language의 언어로 이름과 6자리 코드를 준다")
    void servesGuestNickname() throws IOException {
      RawResponse response =
          send(
              INTERNAL_PORT,
              "POST " + GUEST_NICKNAMES,
              "Content-Length: 0",
              "Accept-Language: ko-KR,ko;q=0.9");

      assertThat(response.status()).isEqualTo(200);
      assertThat(response.bodyText())
          .containsPattern("\\{\"nickname\":\"[^\"]+\",\"nicknameCode\":\"\\d{6}\"}");
      then(userProfileService)
          .should()
          .issueGuestNickname(new IssueGuestIdentityCommand(Language.KO));
    }

    @Test
    @DisplayName("FDH-339 케이스 5 ② — 시스템 계정 첫 RT는 내부 포트로 200이다")
    void servesSystemAccountToken() throws IOException {
      RawResponse response =
          send(INTERNAL_PORT, "POST " + systemAccountTokensPath, "Content-Length: 0");

      assertThat(response.status()).isEqualTo(200);
      assertThat(response.bodyText()).contains("\"refreshToken\":\"").contains("\"expiresAt\":\"");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("com.yris.core.common.InternalPortGuardIntegrationTest#publicOnlyPaths")
    @DisplayName("공개 API와 헬스체크는 없는 경로와 같은 404다")
    void hidesPublicEndpoints(String rawPath, String resourcePath) throws IOException {
      assertNotFoundBody(send(INTERNAL_PORT, "GET " + rawPath), resourcePath, rawPath);
    }

    @Test
    @DisplayName("등록되지 않은 경로는 정적 리소스 처리기와 같은 방식으로 경로를 정리한 404다")
    void normalizesUnmappedPathLikeStaticResources() throws IOException {
      assertNotFoundBody(send(INTERNAL_PORT, "GET /v1//nope;a=b/"), "v1/nope", "/v1//nope;a=b/");
    }
  }

  /** 행 인자: 원문 경로, 정적 리소스 처리기가 계산할 리소스 경로. */
  static Stream<Arguments> pathVariants() {
    return Stream.of(
        Arguments.of(PROFILES, "v1/internal/users/profiles"),
        Arguments.of("/v1/internal;x=1/users/profiles", "v1/internal/users/profiles"),
        Arguments.of("/v1/%69nternal/users/profiles", "v1/%69nternal/users/profiles"),
        Arguments.of("/v1;x/internal/users/profiles", "v1/internal/users/profiles"),
        Arguments.of("/v1/internal/users/profiles;x", "v1/internal/users/profiles"));
  }

  static Stream<Arguments> publicOnlyPaths() {
    return Stream.of(
        Arguments.of("/v1/anime", "v1/anime"), Arguments.of("/actuator/health", "actuator/health"));
  }

  private static void assertNotFoundBody(
      RawResponse response, String resourcePath, String instance) {
    assertThat(response.status()).isEqualTo(404);
    assertThat(response.headers().get("content-type")).startsWith("application/problem+json");
    assertThat(response.bodyText())
        .isEqualTo(
            "{\"detail\":\"No static resource %s.\",\"instance\":\"%s\",\"status\":404,\"title\":\"Not Found\"}"
                .formatted(resourcePath, instance));
  }

  /** 버전 조각만 다른 등록되지 않은 경로가 정적 리소스 처리기에서 받는 404와 같은지 — 가드가 없을 때의 응답과 대조한다. */
  private void assertMatchesUnmappedPath(RawResponse guarded, String rawPath) throws IOException {
    String unmappedPath = rawPath.replace("v1", "v9");
    RawResponse unmapped = send(publicPort, "GET " + unmappedPath + "?ids=" + activeUid);

    assertThat(unmapped.status()).isEqualTo(404);
    assertThat(guarded.bodyText().replace("v1", "v9")).isEqualTo(unmapped.bodyText());
    assertThat(guarded.headers().get("content-type"))
        .isEqualTo(unmapped.headers().get("content-type"));
  }

  /**
   * 요청 스레드 지표가 커넥터마다 생기는가 — StatsD로 나가는 이름 필터는 단위 테스트({@code MetricsExportConfigTest})가 보고, 여기선
   * Tomcat JMX 등록이 켜져 지표가 생기는지 본다. 등록이 꺼져 있으면 기동도 기능도 그대로라 지표가 없다는 것만 드러난다.
   */
  @Nested
  @DisplayName("요청 스레드 지표")
  class RequestThreadMetrics {

    @Test
    @DisplayName("공개·내부 커넥터마다 사용 중·현재·최대가 생긴다")
    void existsPerConnector() {
      String internal = "http-nio-" + INTERNAL_PORT;
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(
              () -> meters.find("tomcat.threads.config.max").tag("name", internal).gauge() != null);

      // 커넥터 이름은 포트를 따른다 — 운영은 http-nio-8080·8081, 임의 포트로 뜬 공개 커넥터는 http-nio-auto-N. 같은 JVM의 다른 테스트
      // 컨텍스트 Tomcat도 JMX에 함께 있어 개수는 세지 않고, 이 컨텍스트만 쓰는 내부 포트 이름과 공개 커넥터 하나가 있는지 본다.
      assertThat(meters.find("tomcat.threads.config.max").gauges())
          .extracting(gauge -> gauge.getId().getTag("name"))
          .contains(internal)
          .anySatisfy(name -> assertThat(name).startsWith("http-nio-").isNotEqualTo(internal));
      assertThat(meters.get("tomcat.threads.config.max").tag("name", internal).gauge().value())
          .isEqualTo(200);
      for (String name : List.of("tomcat.threads.busy", "tomcat.threads.current")) {
        assertThat(meters.find(name).tag("name", internal).gauge()).as(name).isNotNull();
      }
    }
  }
}
