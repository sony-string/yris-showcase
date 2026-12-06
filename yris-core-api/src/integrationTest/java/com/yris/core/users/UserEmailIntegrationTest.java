package com.yris.core.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.AuthProvider;
import com.yris.core.common.security.AuthCookies;
import com.yris.core.common.token.TicketClaims;
import com.yris.core.common.token.TicketProvider;
import com.yris.core.common.token.TicketPurpose;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.GoogleOAuthStub;
import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.users.service.UserService;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 회원 이메일 이관 — 이메일 원천이 {@code users} 컬럼에서 {@code user_email} 행으로 옮겨 간 뒤의 가입·로그인 동기화·내 정보 조회·탈퇴.
 *
 * <p>행은 실제 플로(콜백·가입)로 만든다. 로그인 동기화의 세 갈래는 콜백 전 상태를 정해야 해서 기존 계정만 SQL로 심는다.
 */
class UserEmailIntegrationTest extends AuthIntegrationTestSupport {

  private static final String STUB_EMAIL = "member@example.com";

  @Autowired private TicketProvider ticketProvider;

  @Nested
  @DisplayName("스키마")
  class Schema {

    @Test
    @DisplayName("user_email이 생기고 users에서 email 컬럼이 사라진다")
    void movesEmailToOwnTable() {
      assertThat(columns("user_email"))
          .contains(
              "user_id",
              "credential_id",
              "email",
              "verified",
              "verified_at",
              "replaced_at",
              "created_at",
              "updated_at");
      assertThat(columns("users")).isNotEmpty().doesNotContain("email");
    }

    @Test
    @DisplayName("인증 시각 CHECK와 현재 행 부분 유니크 인덱스가 걸린다")
    void guardsInvariantsInDatabase() {
      assertThat(
              jdbcTemplate.queryForObject(
                  """
                  select count(*) from pg_constraint
                   where conname = 'ck_user_email_verified_at' and contype = 'c'
                  """,
                  Integer.class))
          .isEqualTo(1);
      assertThat(
              jdbcTemplate.queryForObject(
                  "select indexdef from pg_indexes where indexname = 'uk_user_email_current'",
                  String.class))
          .contains("UNIQUE", "(credential_id)", "WHERE (replaced_at IS NULL)");
    }
  }

  @Nested
  @DisplayName("가입 확정")
  class Signup {

    @Test
    @DisplayName("새 자격 증명을 가리키는 인증된 현재 행을 하나 만든다")
    void issuesVerifiedCurrentRow() {
      assertThat(signup(signupTicket(), "privacy-policy=1", "terms=1"))
          .hasStatus(HttpStatus.NO_CONTENT);

      long userId = userId();
      List<Map<String, Object>> rows = data.emailRows(userId);
      assertThat(rows).hasSize(1);
      assertThat(rows.getFirst())
          .containsEntry("email", STUB_EMAIL)
          .containsEntry("verified", true)
          .containsEntry("credential_id", data.credentialRow(userId).get("id"));
      assertThat(rows.getFirst().get("verified_at")).isNotNull();
      assertThat(rows.getFirst().get("replaced_at")).isNull();
    }

    @Test
    @DisplayName("인증 여부 클레임이 없는 옛 티켓도 미인증으로 가입된다")
    void acceptsTicketWithoutClaim() {
      String ticket =
          ticketProvider.issue(
              new TicketClaims(
                  TicketPurpose.SIGNUP,
                  null,
                  AuthProvider.GOOGLE,
                  GoogleOAuthStub.currentSub(),
                  "김영표",
                  STUB_EMAIL,
                  null,
                  null,
                  null));

      assertThat(signup(ticket, "privacy-policy=1", "terms=1")).hasStatus(HttpStatus.NO_CONTENT);

      Map<String, Object> row = data.currentEmailRow(userId());
      assertThat(row).containsEntry("verified", false);
      assertThat(row.get("verified_at")).isNull();
    }

    @Test
    @DisplayName("동의가 미달이면 이메일 행도 남기지 않는다")
    void leavesNoRowOnConsentFailure() {
      assertThat(signup(signupTicket(), "privacy-policy=1"))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("consent-incomplete");
      assertThat(data.countEmailRows()).isZero();
    }
  }

  @Nested
  @DisplayName("콜백 신규 분기")
  class SignupTicket {

    @ParameterizedTest(name = "userinfo 인증 여부 {0}")
    @ValueSource(booleans = {true, false})
    void carriesEmailVerifiedInTicket(boolean verified) {
      GoogleOAuthStub.emailVerified(verified);

      assertThat(ticketProvider.decrypt(signupTicket(), TicketPurpose.SIGNUP))
          .get()
          .extracting(TicketClaims::emailVerified)
          .isEqualTo(verified);
    }
  }

  @Nested
  @DisplayName("로그인 동기화")
  class LoginSync {

    @Test
    @DisplayName("같은 주소면 행을 그대로 두고 미인증을 인증으로 올린다")
    void upgradesSameAddress() {
      long userId = data.activeMember(GoogleOAuthStub.currentSub(), STUB_EMAIL, false);
      Object rowId = data.currentEmailRow(userId).get("id");

      assertThat(callback()).hasStatus(HttpStatus.FOUND);

      assertThat(data.emailRows(userId)).hasSize(1);
      Map<String, Object> row = data.currentEmailRow(userId);
      assertThat(row).containsEntry("id", rowId).containsEntry("verified", true);
      assertThat(row.get("verified_at")).isNotNull();
    }

    @Test
    @DisplayName("주소가 바뀌면 옛 행에 교체 시각을 찍고 새 주소의 현재 행을 하나 만든다")
    void replacesChangedAddress() {
      long userId = data.activeMember(GoogleOAuthStub.currentSub(), "old@yris.live", true);

      assertThat(callback()).hasStatus(HttpStatus.FOUND);

      List<Map<String, Object>> rows = data.emailRows(userId);
      assertThat(rows)
          .extracting(row -> row.get("email"))
          .containsExactly("old@yris.live", STUB_EMAIL);
      assertThat(rows.getFirst().get("replaced_at")).isNotNull();
      assertThat(rows.getLast().get("replaced_at")).isNull();
    }

    @Test
    @DisplayName("현재 행이 없던 계정도 로그인되고 현재 행이 새로 생긴다")
    void issuesMissingRow() {
      long userId = data.activeMember(GoogleOAuthStub.currentSub());
      jdbcTemplate.update("delete from user_email where user_id = ?", userId);

      MvcTestResult result = callback();

      assertThat(result).hasStatus(HttpStatus.FOUND);
      assertThat(cookieValue(result, AuthCookies.REFRESH_TOKEN)).isNotBlank();
      assertThat(data.currentEmailRow(userId)).containsEntry("email", STUB_EMAIL);
    }

    @ParameterizedTest(name = "userinfo 인증 여부 {0}")
    @NullSource
    @ValueSource(booleans = false)
    void keepsVerifiedOnDowngradeOrMissing(Boolean reported) {
      long userId = data.activeMember(GoogleOAuthStub.currentSub(), STUB_EMAIL, true);
      Object verifiedAt = data.currentEmailRow(userId).get("verified_at");
      GoogleOAuthStub.emailVerified(reported);

      List<String> warnings;
      try (CapturedLogs logs = CapturedLogs.of(UserService.class)) {
        assertThat(callback()).hasStatus(HttpStatus.FOUND);
        warnings = logs.warnings();
      }

      assertThat(data.currentEmailRow(userId))
          .containsEntry("verified", true)
          .containsEntry("verified_at", verifiedAt);
      assertThat(warnings).singleElement().asString().doesNotContain(STUB_EMAIL);
    }
  }

  @Nested
  @DisplayName("내 정보 조회")
  class Me {

    @Test
    @DisplayName("이메일을 현재 이메일 행에서 읽어 3필드 그대로 준다")
    void readsEmailFromCurrentRow() {
      GoogleOAuthStub.profile(
          GoogleOAuthStub.currentSub(), "김영표", "u@example.com", "https://cdn.example/p.png");
      String accessToken = authenticate(registeredSession()).accessToken();

      MvcTestResult result =
          mvc.get()
              .uri("/v1/users/me")
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.email").isEqualTo("u@example.com");
      assertThat(result).bodyJson().extractingPath("$").asMap().hasSize(3);
    }

    @Test
    @DisplayName("현재 이메일 행이 없으면 500으로 드러내고 본문에 사유를 싣지 않는다")
    void failsWhenCurrentRowIsMissing() {
      String accessToken = authenticate(registeredSession()).accessToken();
      jdbcTemplate.update("delete from user_email where user_id = ?", userId());

      MvcTestResult result =
          mvc.get()
              .uri("/v1/users/me")
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
              .exchange();

      // 깨진 불변식을 조용히 덮지 않는다. 사유는 서버 로그 몫이라 응답에는 싣지 않는다.
      assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
      assertThat(result).bodyJson().doesNotHavePath("$.detail");
    }
  }

  @Nested
  @DisplayName("탈퇴")
  class Withdrawal {

    @Test
    @DisplayName("users.deleted_at만 세팅하고 이메일 행은 그대로 둔다")
    void keepsEmailRows() {
      Session session = authenticate(registeredSession());
      long userId = userId();
      List<Map<String, Object>> before = data.emailRows(userId);

      assertThat(
              mvc.delete()
                  .uri("/auth/me")
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
                  .cookie(new Cookie(AuthCookies.REFRESH_TOKEN, session.refreshToken())))
          .hasStatus(HttpStatus.NO_CONTENT);

      assertThat(data.userRow(userId).get("deleted_at")).isNotNull();
      assertThat(data.emailRows(userId)).hasSize(1).isEqualTo(before);
    }
  }

  private long userId() {
    return data.activeUserIdOf(GoogleOAuthStub.currentSub());
  }

  private List<String> columns(String table) {
    return jdbcTemplate.queryForList(
        """
        select column_name from information_schema.columns
         where table_schema = 'public' and table_name = ?
        """,
        String.class,
        table);
  }
}
