package com.yris.core.inquiry.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.testsupport.PostgresDataJpaTest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 문의 행이 DB 수준에서 지키는 것 — 제출자 조합, 상태별 스탬프, 이메일 행이 사라질 때의 거동.
 *
 * <p>애플리케이션이 이미 막는 조합들이지만 쓰기 주체가 둘(core-api 접수·어드민 전환)이라 DB 가 마지막 가드다.
 *
 * <p>PostgreSQL 은 제약 위반 뒤 트랜잭션을 abort 상태로 두므로 테스트마다 위반을 하나만 일으킨다.
 */
@PostgresDataJpaTest
class InquiryConstraintTest {

  private static final OffsetDateTime NOW = OffsetDateTime.now(ZoneOffset.UTC);

  @Autowired private JdbcTemplate jdbcTemplate;

  private long categoryId;

  @BeforeEach
  void setUp() {
    categoryId =
        jdbcTemplate.queryForObject(
            "select id from inquiry_category where slug = 'other'", Long.class);
  }

  @Nested
  @DisplayName("제출자 조합")
  class Submitter {

    @Test
    @DisplayName("비회원인데 이메일 행을 가리키면 거부한다")
    void rejectsVisitorPointingAtEmailRow() {
      long userEmailId = insertUserEmail();

      assertThatThrownBy(() -> insertInquiry("visitor", userEmailId, "received", null, null, null))
          .isInstanceOf(DataIntegrityViolationException.class);
    }
  }

  @Nested
  @DisplayName("상태별 스탬프")
  class StatusStamps {

    @Test
    @DisplayName("접수 상태인데 담당자가 찍혀 있으면 거부한다")
    void rejectsReceivedWithAssignee() {
      assertThatThrownBy(() -> insertInquiry("visitor", null, "received", "admin-1", NOW, null))
          .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("처리중인데 담당자가 없으면 거부한다")
    void rejectsInProgressWithoutAssignee() {
      assertThatThrownBy(() -> insertInquiry("visitor", null, "in-progress", null, NOW, null))
          .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("종결인데 종결 시각이 없으면 거부한다")
    void rejectsClosedWithoutClosedAt() {
      assertThatThrownBy(() -> insertInquiry("visitor", null, "completed", "admin-1", NOW, null))
          .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("전이를 마친 종결 상태는 통과한다")
    void acceptsFullyStampedClosure() {
      long inquiryId = insertInquiry("visitor", null, "completed", "admin-1", NOW, NOW);

      assertThat(inquiryRow(inquiryId)).containsEntry("status", "completed");
    }
  }

  @Nested
  @DisplayName("이메일 행 삭제")
  class EmailRowRemoval {

    @Test
    @DisplayName("가리키던 이메일 행이 지워져도 문의는 남고 연결만 끊긴다")
    void keepsInquiryWhenEmailRowIsDeleted() {
      long userEmailId = insertUserEmail();
      long inquiryId = insertInquiry("member", userEmailId, "received", null, null, null);

      jdbcTemplate.update("delete from user_email where id = ?", userEmailId);

      // 계정 파기가 문의를 지우면 처리 이력까지 사라진다 — 끊기는 것은 연결뿐이다.
      Map<String, Object> row = inquiryRow(inquiryId);
      assertThat(row).containsEntry("user_email_id", null);
      assertThat(row).containsEntry("submitter_type", "member");
    }
  }

  private long insertUserEmail() {
    long userId =
        jdbcTemplate.queryForObject(
            """
            insert into users (uid, name, created_at, updated_at)
            values (?, '테스터', ?, ?) returning id
            """,
            Long.class,
            UUID.randomUUID(),
            NOW,
            NOW);
    long credentialId =
        jdbcTemplate.queryForObject(
            """
            insert into credential (user_id, provider, provider_user_id)
            values (?, 'GOOGLE', ?) returning id
            """,
            Long.class,
            userId,
            "google-" + userId);
    return jdbcTemplate.queryForObject(
        """
        insert into user_email (user_id, credential_id, email, verified, verified_at)
        values (?, ?, 'tester@yris.live', true, ?) returning id
        """,
        Long.class,
        userId,
        credentialId,
        NOW);
  }

  private long insertInquiry(
      String submitterType,
      Long userEmailId,
      String status,
      String assigneeAdminId,
      OffsetDateTime inProgressAt,
      OffsetDateTime closedAt) {
    return jdbcTemplate.queryForObject(
        """
        insert into inquiry (category_id, submitter_type, user_email_id, status, content,
                             assignee_admin_id, in_progress_at, closed_at)
        values (?, ?, ?, ?, '내용', ?, ?, ?) returning id
        """,
        Long.class,
        categoryId,
        submitterType,
        userEmailId,
        status,
        assigneeAdminId,
        inProgressAt,
        closedAt);
  }

  private Map<String, Object> inquiryRow(long inquiryId) {
    return jdbcTemplate.queryForMap("select * from inquiry where id = ?", inquiryId);
  }
}
