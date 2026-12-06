package com.yris.admin.curation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 감사 기록이 실패했을 때 <strong>조작이 어떻게 되는가</strong>.
 *
 * <p>감사는 best-effort다 — 조작은 이미 core에 커밋돼 있고 되돌리지 않는다. 그 판단이 실제로 서 있는지는 기록을 <strong>실제로
 * 실패시켜야</strong> 확인되고, admin DB 순단을 실물로 낼 수단이 없으므로 쓰기 경계 하나만 가짜로 갈아 끼운다.
 *
 * <p>클래스를 따로 두는 것은 이 대체가 컨텍스트 전체에 걸리기 때문이다 — 같은 클래스에 정상 기록 검사를 두면 그 검사가 «기록이 늘 실패하는 세계»에서 돌게 된다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "yris.asset.base-url=https://cdn.test")
class CurationAuditFailureIT {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private AuditLogWriter auditLogWriter;

  @Autowired private DatabaseCleaner databaseCleaner;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired private DataSource adminDataSource;

  @BeforeEach
  @AfterEach
  void clearBothDatabases() {
    databaseCleaner.clear();
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Test
  @DisplayName("감사 기록이 터져도 조작은 200이고 core 반영이 그대로 남는다")
  void keepsOperationWhenAuditWriteFails() {
    willThrow(new DataAccessResourceFailureException("admin DB 순단"))
        .given(auditLogWriter)
        .write(any());

    assertThat(
            mvc.post()
                .uri("/v1/curations")
                .session(session())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"slug": "beginner-friendly", "title": {"ko": "입문용"}}
                    """)
                .exchange())
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.slug")
        .isEqualTo("beginner-friendly");

    then(auditLogWriter).should().write(any());
    assertThat(CurationFixtures.countRows(core(), "curation_section"))
        .as("기록 실패가 조작을 되돌리지 않는다")
        .isEqualTo(1);
    assertThat(CurationFixtures.countRows(admin(), "admin_audit_log")).isZero();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient admin() {
    return JdbcClient.create(adminDataSource);
  }
}
