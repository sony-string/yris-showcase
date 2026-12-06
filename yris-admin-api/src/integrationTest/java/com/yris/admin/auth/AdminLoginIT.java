package com.yris.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.AdminAccountFixtures.Account;
import com.yris.admin.testsupport.PostgresWebSpringBootTest;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 로그인부터 로그아웃까지를 진짜 HTTP로 통과시킨다.
 *
 * <p>세션 쿠키는 서블릿 컨테이너가 발급한다 — 컨테이너를 띄우지 않는 계층에서는 쿠키가 아예 나오지 않으므로, 쿠키의 속성과 수명은 여기서만 확인된다.
 */
@PostgresWebSpringBootTest
class AdminLoginIT {

  @LocalServerPort private int port;

  @Autowired private DataSource dataSource;

  private AdminApiClient api;

  @BeforeEach
  void setUp() {
    api = new AdminApiClient(port);
    AdminAccountFixtures.insertAll(dataSource);
  }

  @Nested
  @DisplayName("로그인 성립")
  class Success {

    @Test
    @DisplayName("계정 ID·만료 시각을 돌려주고 세션 쿠키를 발급한다")
    void issuesSessionCookie() {
      AdminApiClient.Response response =
          api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password());

      assertThat(response.status()).isEqualTo(200);
      assertThat(response.body())
          .contains("\"accountId\":\"" + AdminAccountFixtures.KYP.id() + "\"")
          .contains("\"expiresAt\"");
      assertThat(response.sessionCookie()).isPresent();
    }

    @Test
    @DisplayName("세션 쿠키가 스크립트에서 읽히지 않고 HTTPS 전용이며 하루를 산다")
    void sessionCookieCarriesItsAttributes() {
      String setCookie =
          api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password())
              .sessionSetCookie()
              .orElseThrow();

      assertThat(setCookie)
          .contains("HttpOnly")
          .contains("Secure")
          .contains("SameSite=Strict")
          .contains("Path=/")
          // 서버가 쥔 수명과 같은 하루다. 두 값이 갈리면 화면은 살아 있는데 요청만 거부된다.
          .contains("Max-Age=86400")
          // 도메인을 붙이지 않는다 — 붙는 순간 형제 서브도메인 요청에도 쿠키가 따라간다.
          .doesNotContain("Domain=");
    }

    @Test
    @DisplayName("세 계정이 각자 자기 계정 ID를 나르는 세션을 받는다")
    void eachAccountCarriesItsOwnIdentity() {
      for (Account account : AdminAccountFixtures.ALL) {
        String cookie = loginCookie(account);

        assertThat(api.session(cookie).body()).contains("\"accountId\":\"" + account.id() + "\"");
      }
    }

    @Test
    @DisplayName("연속 10회 실패 뒤 11회째 정답이면 로그인된다 — 잠금이 없다")
    void neverLocksOut() {
      for (int attempt = 0; attempt < 10; attempt++) {
        assertThat(api.login(AdminAccountFixtures.KYP.id(), "wrong").status()).isEqualTo(401);
      }

      assertThat(
              api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password())
                  .status())
          .isEqualTo(200);
    }

    @Test
    @DisplayName("비밀번호를 바꾸면 재시작 없이 곧바로 반영된다")
    void reflectsPasswordChangeWithoutRestart() {
      new JdbcTemplate(dataSource)
          .update(
              "UPDATE admin_account SET password_hash = ? WHERE id = ?",
              AdminAccountFixtures.LEE.passwordHash(),
              AdminAccountFixtures.KYP.id());

      assertThat(
              api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password())
                  .status())
          .isEqualTo(401);
      assertThat(
              api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.LEE.password())
                  .status())
          .isEqualTo(200);
    }
  }

  @Nested
  @DisplayName("로그인 실패의 단일 응답")
  class SingleFailureResponse {

    @Test
    @DisplayName("없는 아이디와 틀린 비밀번호가 문자 단위로 같은 응답을 받는다")
    void isIndistinguishable() {
      AdminApiClient.Response wrongPassword =
          api.login(AdminAccountFixtures.KYP.id(), "wrong-password");
      AdminApiClient.Response unknownAccount = api.login("nobody", "wrong-password");

      assertThat(unknownAccount.status()).isEqualTo(wrongPassword.status()).isEqualTo(401);
      assertThat(unknownAccount.body()).isEqualTo(wrongPassword.body());
      assertThat(wrongPassword.body()).contains("\"type\":\"invalid-credentials\"");
    }

    @Test
    @DisplayName("실패한 로그인은 세션도 쿠키도 만들지 않는다")
    void leavesNoSession() {
      AdminApiClient.Response response = api.login(AdminAccountFixtures.KYP.id(), "wrong-password");

      assertThat(response.setCookies()).isEmpty();
    }

    @Test
    @DisplayName("계정이 하나도 없어도 응답은 같은 401이다")
    void looksTheSameWithEmptyTable() {
      AdminAccountFixtures.deleteAll(dataSource);

      AdminApiClient.Response response =
          api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password());

      assertThat(response.status()).isEqualTo(401);
      assertThat(response.body()).contains("\"type\":\"invalid-credentials\"");
    }
  }

  @Nested
  @DisplayName("세션 교체와 공존")
  class SessionIdentity {

    @Test
    @DisplayName("유효한 세션을 들고 다시 로그인하면 새 식별자를 받고 옛 식별자는 죽는다")
    void replacesSessionOnRelogin() {
      String first = loginCookie(AdminAccountFixtures.KYP);

      // 로그인 전에 심어 둔 식별자가 로그인 뒤에도 살아 있으면, 그 값을 아는 쪽이 남의 세션을 타고 들어온다.
      String second =
          api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password(), first)
              .sessionCookie()
              .orElseThrow();

      assertThat(second).isNotEqualTo(first);
      assertThat(api.session(second).status()).isEqualTo(200);
      assertThat(api.session(first).status()).isEqualTo(401);
    }

    @Test
    @DisplayName("같은 계정의 두 세션이 공존하고 한쪽 로그아웃이 다른 쪽을 끊지 않는다")
    void allowsConcurrentSessions() {
      String desktop = loginCookie(AdminAccountFixtures.KYP);
      String laptop = loginCookie(AdminAccountFixtures.KYP);

      assertThat(api.logout(desktop).status()).isEqualTo(200);

      assertThat(api.session(desktop).status()).isEqualTo(401);
      assertThat(api.session(laptop).status()).isEqualTo(200);
    }

    /**
     * 세션 식별자를 실어 나르는 채널은 쿠키 하나여야 한다.
     *
     * <p>서블릿 컨테이너는 기본적으로 URL 경로 파라미터로도 세션을 추적한다. 그 채널이 열려 있으면 {@code HttpOnly}·{@code
     * Secure}·{@code SameSite}가 하나도 적용되지 않는 두 번째 인증 경로가 생기고, 하루짜리 자격증명이 요청 라인에 실려 액세스 로그·프록시
     * 로그·브라우저 히스토리에 평문으로 남는다.
     */
    @Test
    @DisplayName("세션 식별자를 URL에 실은 요청은 통하지 않는다")
    void rejectsUrlBorneSessionIdentifier() {
      String cookie = loginCookie(AdminAccountFixtures.KYP);
      String identifier = cookie.substring(cookie.indexOf('=') + 1);

      AdminApiClient.Response response = api.get("/auth/session;ADMIN_SESSION=" + identifier, null);

      assertThat(response.status()).isEqualTo(401);
    }

    @Test
    @DisplayName("존재한 적 없는 식별자는 거부된다")
    void rejectsUnknownSessionIdentifier() {
      AdminApiClient.Response response =
          api.session("ADMIN_SESSION=0123456789ABCDEF0123456789ABCDEF");

      assertThat(response.status()).isEqualTo(401);
      assertThat(response.body()).contains("\"type\":\"unauthenticated\"");
    }
  }

  @Nested
  @DisplayName("로그아웃")
  class Logout {

    @Test
    @DisplayName("그 세션을 즉시 실효시키고 삭제 쿠키를 내린다")
    void invalidatesImmediately() {
      String cookie = loginCookie(AdminAccountFixtures.KYP);

      AdminApiClient.Response response = api.logout(cookie);

      assertThat(response.status()).isEqualTo(200);
      assertThat(response.body()).isEmpty();
      assertThat(response.setCookies()).anyMatch(value -> value.contains("Max-Age=0"));
      assertThat(api.session(cookie).status()).isEqualTo(401);
    }

    @Test
    @DisplayName("세션 없이 불러도, 이미 없어진 식별자로 불러도 같은 200이다")
    void isIdempotent() {
      String cookie = loginCookie(AdminAccountFixtures.KYP);
      api.logout(cookie);

      assertThat(api.logout(null).status()).isEqualTo(200);
      assertThat(api.logout(cookie).status()).isEqualTo(200);
      assertThat(api.logout(cookie).setCookies()).anyMatch(value -> value.contains("Max-Age=0"));
    }
  }

  @Nested
  @DisplayName("남기지 않는 것")
  @ExtendWith(OutputCaptureExtension.class)
  class LeavesNoTrace {

    @Test
    @DisplayName("로그에 계정 ID도 입력 평문도 남지 않는다")
    void writesNothingToTheLog(CapturedOutput output) {
      api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password());
      api.login(AdminAccountFixtures.KYP.id(), "wrong-password-in-the-log");

      assertThat(output.getAll())
          .doesNotContain(AdminAccountFixtures.KYP.password())
          .doesNotContain("wrong-password-in-the-log")
          .doesNotContain(AdminAccountFixtures.KYP.id());
    }

    @Test
    @DisplayName("성공도 실패도 어떤 표에도 행을 남기지 않는다")
    void writesNothingAnywhere() {
      List<String> before = tableRowCounts();

      api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password());
      api.login(AdminAccountFixtures.KYP.id(), "wrong-password");

      assertThat(tableRowCounts()).isEqualTo(before);
    }

    @Test
    @DisplayName("계정 표에 마지막 로그인 시각 같은 칸이 없다")
    void accountTableHasNoLoginTrace() {
      List<String> columns =
          new JdbcTemplate(dataSource)
              .queryForList(
                  """
                  SELECT column_name FROM information_schema.columns
                   WHERE table_schema = 'public' AND table_name = 'admin_account'
                   ORDER BY column_name
                  """,
                  String.class);

      assertThat(columns).containsExactly("created_at", "id", "password_hash");
    }
  }

  @Test
  @DisplayName("어드민 계정은 유저 인증과 저장소를 공유하지 않는다")
  void doesNotShareCredentialsWithUsers() {
    JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);

    // 계정 원천은 어드민 자기 논리 DB의 표 하나다.
    assertThat(jdbcTemplate.queryForObject("SELECT current_database()", String.class))
        .isEqualTo("yris_admin");
    // 유저 자격증명 표는 이 DB에 존재하지 않는다.
    assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT count(*) FROM information_schema.tables
                 WHERE table_schema = 'public' AND table_name IN ('users', 'credential')
                """,
                Integer.class))
        .isZero();
  }

  private String loginCookie(Account account) {
    return api.login(account.id(), account.password()).sessionCookie().orElseThrow();
  }

  private List<String> tableRowCounts() {
    JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
    List<String> tables =
        jdbcTemplate.queryForList(
            """
            SELECT table_name FROM information_schema.tables
             WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
             ORDER BY table_name
            """,
            String.class);
    return tables.stream()
        .map(
            table ->
                table
                    + "="
                    + jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM \"" + table + "\"", Long.class))
        .toList();
  }
}
