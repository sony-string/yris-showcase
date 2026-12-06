package com.yris.admin.inquiry;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 상태 전환을 <strong>실제 행 위에서</strong> 돌린다 — 잠금·스탬프·경합까지.
 *
 * <p>전이 판정 자체는 단위 시험이 조합을 덮는다. 여기서만 볼 수 있는 것은 셋이다: 스탬프가 실제로 행에 남는가, 동시 전환이 담당자를 한 명으로 남기는가, 그리고 이
 * 조작이 <strong>감사 로그를 남기지 않는다</strong>는 것.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class InquiryTransitionIT {

  private static final String ADMIN_A = AdminSessionTestSupport.ACCOUNT_ID;
  private static final String ADMIN_B = AdminAccountFixtures.LEE.id();

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 9, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @BeforeEach
  void prepare() {
    clearCore();
    InquiryFixtures.seedCategories(core());
  }

  @AfterEach
  void clear() {
    clearCore();
  }

  @Nested
  @DisplayName("전환")
  class Transition {

    @Test
    @DisplayName("접수를 처리중으로 바꾸면 수행자가 담당자로 찍힌다")
    void startsProgress() {
      long inquiryId = receivedInquiry();

      MvcTestResult result = changeStatus(inquiryId, "{\"status\":\"in-progress\"}", ADMIN_A);

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("in-progress");
      assertThat(result).bodyJson().extractingPath("$.assigneeAdminId").isEqualTo(ADMIN_A);

      Map<String, Object> row = inquiryRow(inquiryId);
      assertThat(row)
          .containsEntry("status", "in-progress")
          .containsEntry("assignee_admin_id", ADMIN_A);
      assertThat(row.get("in_progress_at")).isNotNull();
      assertThat(row.get("closed_at")).isNull();
    }

    @Test
    @DisplayName("담당자가 종결하면 종결 시각과 메모가 남는다")
    void closesAsAssignee() {
      long inquiryId = inProgressInquiry(ADMIN_A);

      MvcTestResult result =
          changeStatus(inquiryId, "{\"status\":\"completed\",\"note\":\" 메일로 답변함 \"}", ADMIN_A);

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.closingNote").isEqualTo("메일로 답변함");

      Map<String, Object> row = inquiryRow(inquiryId);
      assertThat(row).containsEntry("status", "completed").containsEntry("closing_note", "메일로 답변함");
      assertThat(row.get("closed_at")).isNotNull();
    }

    @Test
    @DisplayName("담당자의 같은 상태 재요청은 200이고 스탬프가 그대로다")
    void acceptsRetryFromAssignee() {
      long inquiryId = inProgressInquiry(ADMIN_A);
      Object stampedAt = inquiryRow(inquiryId).get("in_progress_at");

      assertThat(changeStatus(inquiryId, "{\"status\":\"in-progress\"}", ADMIN_A)).hasStatusOk();

      // 화면의 중복 클릭·재시도를 성공으로 흡수하되, 시작 시각을 다시 찍지는 않는다.
      assertThat(inquiryRow(inquiryId)).containsEntry("in_progress_at", stampedAt);
    }

    @Test
    @DisplayName("담당자가 아닌 어드민의 종결·같은 상태 요청은 409에 현재 상태와 담당자를 싣는다")
    void rejectsAnotherAdmin() {
      long inquiryId = inProgressInquiry(ADMIN_A);

      MvcTestResult closing = changeStatus(inquiryId, "{\"status\":\"no-reply-needed\"}", ADMIN_B);
      MvcTestResult sameStatus = changeStatus(inquiryId, "{\"status\":\"in-progress\"}", ADMIN_B);

      for (MvcTestResult result : List.of(closing, sameStatus)) {
        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("inquiry-status-conflict");
        assertThat(result).bodyJson().extractingPath("$.currentStatus").isEqualTo("in-progress");
        assertThat(result).bodyJson().extractingPath("$.assigneeAdminId").isEqualTo(ADMIN_A);
      }
      assertThat(inquiryRow(inquiryId)).containsEntry("assignee_admin_id", ADMIN_A);
    }

    /**
     * 동시 전환 — 잠금이 줄을 세우므로 결과가 갈린다.
     *
     * <p>둘 다 200이 되면 담당자가 덮이고, 둘 다 409면 아무도 처리하지 못한다. 어느 쪽이 이겼는지는 고정하지 않는다 — 고정할 수 있는 것은
     * <strong>담당자가 한 명</strong>이라는 사실이다.
     */
    @Test
    @DisplayName("동시에 처리중으로 바꾸면 하나만 성공하고 담당자는 한 명이다")
    void serializesConcurrentTransitions() throws Exception {
      long inquiryId = receivedInquiry();

      List<Integer> statuses;
      try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
        Callable<Integer> byA =
            () ->
                changeStatus(inquiryId, "{\"status\":\"in-progress\"}", ADMIN_A)
                    .getResponse()
                    .getStatus();
        Callable<Integer> byB =
            () ->
                changeStatus(inquiryId, "{\"status\":\"in-progress\"}", ADMIN_B)
                    .getResponse()
                    .getStatus();
        List<Future<Integer>> futures = executor.invokeAll(List.of(byA, byB));
        statuses = List.of(futures.get(0).get(), futures.get(1).get());
      }

      assertThat(statuses)
          .containsExactlyInAnyOrder(HttpStatus.OK.value(), HttpStatus.CONFLICT.value());
      assertThat(inquiryRow(inquiryId).get("assignee_admin_id")).isIn(ADMIN_A, ADMIN_B);
    }
  }

  @Nested
  @DisplayName("부수효과")
  class SideEffects {

    @Test
    @DisplayName("전환은 감사 로그를 남기지 않는다")
    void writesNoAuditLog() {
      long inquiryId = receivedInquiry();
      // 어드민 DB 는 이 테스트가 비우지 않는다(계정 상태를 다른 테스트가 쓴다) — 절대 건수 대신 변화량을 본다.
      long before = auditLogCount();

      changeStatus(inquiryId, "{\"status\":\"in-progress\"}", ADMIN_A);
      changeStatus(inquiryId, "{\"status\":\"in-progress\"}", ADMIN_A);
      changeStatus(inquiryId, "{\"status\":\"completed\"}", ADMIN_A);

      // 담당자 이름이 곧 처리 기록이라 별도 이력을 두지 않는다 — 감사 로그는 저작·게시 조작의 자리다.
      assertThat(auditLogCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("전환이 접수 내용을 건드리지 않는다")
    void leavesSubmittedContentUntouched() {
      long inquiryId = receivedInquiry();
      Map<String, Object> before = inquiryRow(inquiryId);

      changeStatus(inquiryId, "{\"status\":\"in-progress\"}", ADMIN_A);

      Map<String, Object> after = inquiryRow(inquiryId);
      assertThat(after)
          .containsEntry("content", before.get("content"))
          .containsEntry("category_id", before.get("category_id"))
          .containsEntry("submitter_type", before.get("submitter_type"))
          .containsEntry("created_at", before.get("created_at"));
    }
  }

  private long auditLogCount() {
    return jdbcTemplate.queryForObject("select count(*) from admin_audit_log", Long.class);
  }

  private long receivedInquiry() {
    return InquiryFixtures.insertVisitorInquiry(core(), "other", "문의 내용", BASE_TIME);
  }

  private long inProgressInquiry(String assignee) {
    long inquiryId = receivedInquiry();
    InquiryFixtures.stamp(
        core(), inquiryId, "in-progress", assignee, BASE_TIME.plusHours(1), null, null);
    return inquiryId;
  }

  private MvcTestResult changeStatus(long inquiryId, String body, String actor) {
    return mvc.post()
        .uri("/v1/inquiries/{inquiryId}/status", inquiryId)
        .session(AdminSessionTestSupport.authenticatedSession(actor, Instant.now()))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private Map<String, Object> inquiryRow(long inquiryId) {
    return core()
        .sql("SELECT * FROM inquiry WHERE id = :id")
        .param("id", inquiryId)
        .query()
        .singleRow();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private void clearCore() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }
}
