package com.yris.admin.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.PostgresDataJpaTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code admin_account} 표가 스스로 지키는 것 — {@code db/migration/V1__create_admin_account.sql}의 검사 제약.
 *
 * <p>비밀번호 해시의 반복 횟수(코스트)는 앱이 정하지 않는다 — 해시를 만드는 사람이 정한다. 그래서 값을 묶는 유일한 수단이 스키마이고, 그것이 실제로 무는지가 여기서
 * 확인된다. 왜 다른 값이면 안 되는지는 {@link com.yris.admin.auth.service.AdminAuthService}가 적고 있다.
 *
 * <p>리포지토리를 거치지 않고 SQL로 직접 넣는다 — 검사 대상이 매핑이 아니라 제약이고, 운영자가 계정을 등록하는 경로도 이 모양이다.
 */
@PostgresDataJpaTest
class AdminAccountSchemaTest {

  /** 접두만 다르고 코스트·길이는 같은 셋. 검증기가 받아들이는 접두와 같은 목록이다. */
  private static final String COST_TEN_TAIL =
      "Kth07dMBmXy.kmCVdBlMG.K88O475ybaRxiYyQMo2vPrCRLa.Ju3m";

  private static final String COST_EIGHT_HASH =
      "$2y$08$EJVjHc9dY8q.LG8Lw46Ag.NUOE76FoCMKRTJagqkYGNVz.uQxUQDe";

  @Autowired private DataSource dataSource;

  private JdbcTemplate jdbcTemplate;

  @BeforeEach
  void setUp() {
    jdbcTemplate = new JdbcTemplate(dataSource);
    jdbcTemplate.update("DELETE FROM admin_account");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"$2a$10$", "$2b$10$", "$2y$10$"})
  @DisplayName("허용 접두 셋의 코스트 10 해시는 저장된다")
  void acceptsCostTenHashes(String prefix) {
    assertThatCode(() -> insert("admin-" + prefix.charAt(2), prefix + COST_TEN_TAIL))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        // 코스트 8 — 실계정이 더 빨라져 없는 아이디 쪽이 느려진다.
        "$2y$08$EJVjHc9dY8q.LG8Lw46Ag.NUOE76FoCMKRTJagqkYGNVz.uQxUQDe",
        // 코스트 12 — 반대 방향으로 같은 단서가 남는다.
        "$2y$12$esfyoRXIi77E1KAGdAqHBOAkQrd6tSQKaYFO4TT7y5eBJEOoydOcC",
        // 해시가 아니라 평문
        "admin-example-secret-1",
        // 한 글자 잘린 값
        "$2y$10$Kth07dMBmXy.kmCVdBlMG.K88O475ybaRxiYyQMo2vPrCRLa.Ju3",
        // bcrypt 알파벳 밖의 문자
        "$2y$10$Kth07dMBmXy.kmCVdBlMG.K88O475ybaRxiYyQMo2vPrCRLa.Ju3!"
      })
  @DisplayName("코스트 10이 아니거나 형식이 깨진 값은 저장되지 않는다")
  void rejectsEverythingElse(String passwordHash) {
    assertThatThrownBy(() -> insert("admin-example", passwordHash))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("이미 저장된 행의 코스트를 낮추는 UPDATE도 거부된다")
  void rejectsCostLoweringUpdate() {
    insert(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.passwordHash());

    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    "UPDATE admin_account SET password_hash = ? WHERE id = ?",
                    COST_EIGHT_HASH,
                    AdminAccountFixtures.KYP.id()))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private void insert(String id, String passwordHash) {
    jdbcTemplate.update(
        "INSERT INTO admin_account (id, password_hash) VALUES (?, ?)", id, passwordHash);
  }
}
