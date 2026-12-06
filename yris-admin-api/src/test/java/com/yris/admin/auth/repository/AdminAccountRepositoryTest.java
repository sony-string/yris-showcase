package com.yris.admin.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.auth.entity.AdminAccount;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.PostgresDataJpaTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 계정 조회 매핑.
 *
 * <p>행을 SQL로 직접 넣는다 — 앱에 계정을 만드는 코드 경로가 없어 리포지토리로 넣을 수단 자체가 없고, 운영자가 등록하는 경로도 이 모양이다.
 *
 * <p>표가 스스로 지키는 제약은 {@link com.yris.admin.auth.AdminAccountSchemaTest} 몫이다.
 */
@PostgresDataJpaTest
class AdminAccountRepositoryTest {

  @Autowired private AdminAccountRepository adminAccountRepository;
  @Autowired private DataSource dataSource;

  private JdbcTemplate jdbcTemplate;

  @BeforeEach
  void setUp() {
    jdbcTemplate = new JdbcTemplate(dataSource);
    jdbcTemplate.update("DELETE FROM admin_account");
  }

  @Test
  @DisplayName("아이디로 계정 한 행을 읽는다")
  void findsAccountById() {
    insert(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.passwordHash());

    AdminAccount account =
        adminAccountRepository.findById(AdminAccountFixtures.KYP.id()).orElseThrow();

    assertThat(account.getId()).isEqualTo(AdminAccountFixtures.KYP.id());
    assertThat(account.getPasswordHash()).isEqualTo(AdminAccountFixtures.KYP.passwordHash());
  }

  @Test
  @DisplayName("없는 아이디는 빈 결과다")
  void returnsEmptyForUnknownId() {
    assertThat(adminAccountRepository.findById("nobody")).isEmpty();
  }

  @Test
  @DisplayName("생성 시각은 DB가 채운다 — 앱이 넣지 않는다")
  void createdAtComesFromDatabase() {
    insert(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.passwordHash());

    assertThat(adminAccountRepository.findById(AdminAccountFixtures.KYP.id()).orElseThrow())
        .extracting(AdminAccount::getCreatedAt)
        .isNotNull();
  }

  private void insert(String id, String passwordHash) {
    jdbcTemplate.update(
        "INSERT INTO admin_account (id, password_hash) VALUES (?, ?)", id, passwordHash);
  }
}
