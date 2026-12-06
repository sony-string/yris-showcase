package com.yris.core.users.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.common.AuthProvider;
import com.yris.core.testsupport.PostgresDataJpaTest;
import com.yris.core.users.entity.Credential;
import com.yris.core.users.entity.User;
import com.yris.core.users.entity.UserEmail;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 이메일 행의 DB 가드 — 인증 시각 CHECK와 자격 증명당 현재 행 하나를 지키는 부분 유니크 인덱스.
 *
 * <p>PostgreSQL은 제약 위반 뒤 트랜잭션을 abort 상태로 두므로 테스트마다 위반을 하나만 일으킨다.
 */
@PostgresDataJpaTest
class UserEmailRepositoryTest {

  private static final Instant NOW = Instant.parse("2026-09-15T00:00:00Z");

  @Autowired private UserEmailRepository userEmailRepository;
  @Autowired private TestEntityManager entityManager;
  @Autowired private JdbcTemplate jdbcTemplate;

  private User user;
  private Credential credential;

  @BeforeEach
  void setUp() {
    user = entityManager.persist(User.register(UUID.randomUUID(), "김영표", null, NOW));
    credential = entityManager.persist(Credential.issue(user, AuthProvider.GOOGLE, "google-sub-1"));
    entityManager.flush();
  }

  @Nested
  @DisplayName("현재 행 조회")
  class CurrentLookup {

    @Test
    @DisplayName("교체된 옛 행은 자격 증명으로도 계정으로도 찾히지 않는다")
    void excludesReplacedRows() {
      UserEmail old =
          userEmailRepository.saveAndFlush(
              UserEmail.issue(user, credential, "old@yris.live", true, NOW));
      old.markReplaced(NOW.plusSeconds(60));
      userEmailRepository.flush();
      userEmailRepository.saveAndFlush(
          UserEmail.issue(user, credential, "new@yris.live", false, NOW.plusSeconds(60)));
      entityManager.clear();

      assertThat(userEmailRepository.findCurrentByCredentialId(credential.getId()))
          .get()
          .extracting(UserEmail::getEmail)
          .isEqualTo("new@yris.live");
      assertThat(userEmailRepository.findCurrentByUserId(user.getId()))
          .extracting(UserEmail::getEmail)
          .containsExactly("new@yris.live");
    }
  }

  @Nested
  @DisplayName("인증 시각 CHECK")
  class VerifiedAtCheck {

    @ParameterizedTest(name = "verified={0}, 인증 시각 있음={1}")
    @CsvSource({"false, true", "true, false"})
    void rejectsMismatchedVerifiedAt(boolean verified, boolean withVerifiedAt) {
      OffsetDateTime at = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);

      assertThatThrownBy(
              () ->
                  jdbcTemplate.update(
                      """
                      insert into user_email
                          (user_id, credential_id, email, verified, verified_at, created_at,
                           updated_at)
                      values (?, ?, 'member@example.com', ?, ?, ?, ?)
                      """,
                      user.getId(),
                      credential.getId(),
                      verified,
                      withVerifiedAt ? at : null,
                      at,
                      at))
          .isInstanceOf(DataIntegrityViolationException.class);
    }
  }

  @Nested
  @DisplayName("현재 행 부분 유니크 인덱스")
  class CurrentRowUniqueness {

    @Test
    @DisplayName("같은 자격 증명에 교체되지 않은 행 두 개는 거부한다")
    void rejectsSecondCurrentRow() {
      userEmailRepository.saveAndFlush(UserEmail.issue(user, credential, "a@yris.live", true, NOW));

      assertThatThrownBy(
              () ->
                  userEmailRepository.saveAndFlush(
                      UserEmail.issue(user, credential, "b@yris.live", true, NOW)))
          .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("교체된 옛 행은 몇 개든 현재 행 하나와 공존한다")
    void allowsManyReplacedRows() {
      for (String address : new String[] {"a@yris.live", "b@yris.live"}) {
        UserEmail row =
            userEmailRepository.saveAndFlush(UserEmail.issue(user, credential, address, true, NOW));
        row.markReplaced(NOW.plusSeconds(60));
        userEmailRepository.flush();
      }

      assertThatCode(
              () ->
                  userEmailRepository.saveAndFlush(
                      UserEmail.issue(user, credential, "c@yris.live", true, NOW)))
          .doesNotThrowAnyException();
    }
  }
}
