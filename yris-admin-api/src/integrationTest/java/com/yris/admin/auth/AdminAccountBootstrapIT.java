package com.yris.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.AdminAccountFixtures.Account;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 계정이 없는 서버는 어떻게 뜨는가.
 *
 * <p>표는 마이그레이션이 만들고 행은 사람이 넣는다. 그래서 <strong>최초 배포는 반드시 계정 0건으로 뜬다</strong> — 그 상태를 기동 실패로 다루면 배포
 * 파이프라인이 첫 배포를 장애로 오인한다.
 *
 * <p>계정 0건은 위험하지 않다. 열리는 것이 아니라 아무도 들어오지 못하는 상태다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class AdminAccountBootstrapIT {

  @Autowired private MockMvcTester mvc;
  @Autowired private DataSource dataSource;

  @Test
  @DisplayName("계정이 0건이어도 앱이 뜨고, 그 상태에서 통과하는 로그인은 없다")
  void startsWithoutAccounts() {
    AdminAccountFixtures.deleteAll(dataSource);

    assertThat(rowCount()).isZero();
    assertThat(login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password()))
        .hasStatus(HttpStatus.UNAUTHORIZED)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-credentials");
  }

  /**
   * 기동은 계정 표의 내용을 보지 않는다.
   *
   * <p>그래서 "행이 있는 상태로 뜬 서버"와 "행이 없는 상태로 뜬 서버"의 동작 차이가 없다 — 같은 컨텍스트에서 표를 비웠다 채우는 것으로 두 상태를 다 확인할 수
   * 있고, 등록된 계정 수만큼 로그인이 성립한다.
   */
  @Test
  @DisplayName("행이 들어오면 재시작 없이 등록된 계정 전부가 로그인된다")
  void picksUpAccountsWithoutRestart() {
    AdminAccountFixtures.deleteAll(dataSource);
    assertThat(login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password()))
        .hasStatus(HttpStatus.UNAUTHORIZED);

    AdminAccountFixtures.insertAll(dataSource);

    assertThat(rowCount()).isEqualTo(AdminAccountFixtures.ALL.size());
    for (Account account : AdminAccountFixtures.ALL) {
      assertThat(login(account.id(), account.password())).as(account.id()).hasStatusOk();
    }
  }

  private MvcTestResult login(String id, String password) {
    return mvc.post()
        .uri("/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"id\":\"%s\",\"password\":\"%s\"}".formatted(id, password))
        .exchange();
  }

  private int rowCount() {
    return new JdbcTemplate(dataSource)
        .queryForObject("SELECT count(*) FROM admin_account", Integer.class);
  }
}
