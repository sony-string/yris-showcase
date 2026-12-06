package com.yris.admin.inquiry;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.inquiry.InquiryFixtures.Member;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 문의 목록·상세를 <strong>실제 core 스키마 위에서</strong> 돌린다.
 *
 * <p>HTTP 로 두드리는 것은 이 조회가 지는 약속에 <strong>응답의 모양</strong>이 포함되기 때문이다 — 화면은 이 응답 하나로 목록 행과 제출자 표시를 함께
 * 그리므로 필드 이름·중첩 형태·«없음»의 표현이 곧 계약이다.
 *
 * <p>카테고리는 소유 레포의 시드 구문으로 세운다. 정리 헬퍼가 core 를 통째로 비우므로 테스트마다 다시 세워야 하고, 문구를 여기 옮겨 적으면 시드의 정본이 두 벌이
 * 된다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class InquiryQueryIT {

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 9, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  @Autowired private MockMvcTester mvc;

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
  @DisplayName("카테고리 목록")
  class Categories {

    @Test
    @DisplayName("숨긴 것까지 표시 순서대로 주고 숨김 여부를 값으로 알려 준다")
    void listsEveryCategory() {
      InquiryFixtures.hideCategory(core(), "bug-report");

      MvcTestResult result = get("/v1/inquiry-categories");

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.items.length()").isEqualTo(6);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[*].slug")
          .asArray()
          .containsExactly(
              "anime-request",
              "guide-error-report",
              "bug-report",
              "feature-request",
              "partnership",
              "other");
      assertThat(result).bodyJson().extractingPath("$.items[2].hidden").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.items[2].label").isEqualTo("버그 리포트");
      assertThat(result).bodyJson().extractingPath("$.items[0].hidden").isEqualTo(false);
    }
  }

  @Nested
  @DisplayName("목록")
  class Listing {

    @Test
    @DisplayName("최신순 한 페이지와 전체 건수를 준다")
    void listsFirstPage() {
      for (int index = 0; index < 12; index++) {
        InquiryFixtures.insertVisitorInquiry(
            core(), "other", "문의 %d".formatted(index), BASE_TIME.plusMinutes(index));
      }

      MvcTestResult result = get("/v1/inquiries");

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.items.length()").isEqualTo(10);
      assertThat(result).bodyJson().extractingPath("$.page").isEqualTo(1);
      assertThat(result).bodyJson().extractingPath("$.size").isEqualTo(10);
      assertThat(result).bodyJson().extractingPath("$.totalCount").isEqualTo(12);
      // 정렬은 계약이다 — 마지막에 심은 문의가 첫 줄이다.
      assertThat(result).bodyJson().extractingPath("$.items[0].displayTitle").isEqualTo("문의 11");
    }

    @Test
    @DisplayName("범위 밖 페이지는 빈 목록이고 전체 건수는 그대로다")
    void answersEmptyPageBeyondRange() {
      for (int index = 0; index < 12; index++) {
        InquiryFixtures.insertVisitorInquiry(core(), "other", "문의", BASE_TIME.plusMinutes(index));
      }

      MvcTestResult result = get("/v1/inquiries?page=5");

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.items.length()").isEqualTo(0);
      assertThat(result).bodyJson().extractingPath("$.totalCount").isEqualTo(12);
    }

    @Test
    @DisplayName("카테고리·상태 필터가 각각 걸린다")
    void filtersByCategoryAndStatus() {
      Member member = member();
      long reportEpisode = InquiryFixtures.insertEpisode(core(), "진격의 거인", 1, 5);
      InquiryFixtures.insertReportInquiry(
          core(), member.currentEmailId(), reportEpisode, "timeline", "spoiler", "ko");
      long other = InquiryFixtures.insertVisitorInquiry(core(), "other", "기타 문의", BASE_TIME);
      InquiryFixtures.stamp(
          core(), other, "in-progress", "admin-example", BASE_TIME.plusMinutes(1), null, null);

      assertThat(get("/v1/inquiries?category=guide-error-report"))
          .bodyJson()
          .extractingPath("$.items[*].category")
          .asArray()
          .containsExactly("guide-error-report");
      assertThat(get("/v1/inquiries?status=received"))
          .bodyJson()
          .extractingPath("$.items[*].category")
          .asArray()
          .containsExactly("guide-error-report");
      assertThat(get("/v1/inquiries?status=in-progress"))
          .bodyJson()
          .extractingPath("$.items[*].category")
          .asArray()
          .containsExactly("other");
    }

    @Test
    @DisplayName("제출자 필터는 옛 이메일 행을 가리키는 문의까지 모은다")
    void filtersBySubmitterAcrossEmailRows() {
      UUID uid = UUID.randomUUID();
      Member member = InquiryFixtures.insertMember(core(), uid, "김영표", "yp@example.com", true);
      long replacedEmailId = InquiryFixtures.insertReplacedEmail(core(), member, "old@yris.live");
      InquiryFixtures.insertMemberInquiry(
          core(), "other", member.currentEmailId(), "첫 문의", BASE_TIME);
      InquiryFixtures.insertMemberInquiry(
          core(), "other", member.currentEmailId(), "둘째 문의", BASE_TIME.plusMinutes(1));
      InquiryFixtures.insertMemberInquiry(
          core(), "other", replacedEmailId, "주소 바꾸기 전 문의", BASE_TIME.plusMinutes(2));
      InquiryFixtures.insertVisitorInquiry(core(), "other", "남의 문의", BASE_TIME.plusMinutes(3));

      MvcTestResult result = get("/v1/inquiries?submitterUid=" + uid);

      // 옛 주소로 낸 문의도 같은 사람의 것이다 — 이력을 따라가지 않으면 「이 사람의 문의」가 쪼개진다.
      assertThat(result).bodyJson().extractingPath("$.totalCount").isEqualTo(3);
    }

    @Test
    @DisplayName("필터 셋을 함께 걸면 모두 만족하는 것만 남는다")
    void combinesFilters() {
      UUID uid = UUID.randomUUID();
      Member member = InquiryFixtures.insertMember(core(), uid, "김영표", "yp@example.com", true);
      long target =
          InquiryFixtures.insertMemberInquiry(
              core(), "other", member.currentEmailId(), "대상", BASE_TIME);
      InquiryFixtures.stamp(
          core(), target, "in-progress", "admin-example", BASE_TIME.plusMinutes(1), null, null);
      InquiryFixtures.insertMemberInquiry(
          core(), "partnership", member.currentEmailId(), "카테고리가 다르다", BASE_TIME);
      InquiryFixtures.insertMemberInquiry(
          core(), "other", member.currentEmailId(), "상태가 다르다", BASE_TIME);

      MvcTestResult result =
          get("/v1/inquiries?category=other&status=in-progress&submitterUid=" + uid);

      assertThat(result).bodyJson().extractingPath("$.totalCount").isEqualTo(1);
      assertThat(result).bodyJson().extractingPath("$.items[0].displayTitle").isEqualTo("대상");
    }

    @Test
    @DisplayName("없는 계정의 식별자는 빈 목록이다")
    void answersEmptyForUnknownAccount() {
      InquiryFixtures.insertVisitorInquiry(core(), "other", "문의", BASE_TIME);

      MvcTestResult result = get("/v1/inquiries?submitterUid=" + UUID.randomUUID());

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.totalCount").isEqualTo(0);
    }

    @Test
    @DisplayName("숨긴 카테고리의 기존 문의도 목록에 남는다")
    void keepsInquiriesOfHiddenCategory() {
      InquiryFixtures.insertVisitorInquiry(core(), "other", "숨기기 전 문의", BASE_TIME);
      InquiryFixtures.hideCategory(core(), "other");

      MvcTestResult result = get("/v1/inquiries");

      // 숨김은 새 접수를 막는 값이다 — 이미 받은 문의는 처리해야 한다.
      assertThat(result).bodyJson().extractingPath("$.totalCount").isEqualTo(1);
      assertThat(result).bodyJson().extractingPath("$.items[0].category").isEqualTo("other");
    }
  }

  @Nested
  @DisplayName("신고 맥락")
  class ReportContext {

    @Test
    @DisplayName("신고는 작품·시즌·회차와 목차·유형을 싣고 비신고는 report가 없다")
    void carriesReportOnlyForReports() {
      Member member = member();
      long episodeId = InquiryFixtures.insertEpisode(core(), "진격의 거인", 2, 5);
      InquiryFixtures.insertReportInquiry(
          core(), member.currentEmailId(), episodeId, "timeline", "spoiler", "ko");
      InquiryFixtures.insertVisitorInquiry(core(), "other", "기타 문의", BASE_TIME);

      MvcTestResult report = get("/v1/inquiries?category=guide-error-report");
      assertThat(report)
          .bodyJson()
          .extractingPath("$.items[0].report.animeTitle")
          .isEqualTo("진격의 거인");
      assertThat(report).bodyJson().extractingPath("$.items[0].report.seasonNumber").isEqualTo(2);
      assertThat(report).bodyJson().extractingPath("$.items[0].report.episodeNumber").isEqualTo(5);
      assertThat(report)
          .bodyJson()
          .extractingPath("$.items[0].report.blockType")
          .isEqualTo("timeline");
      assertThat(report)
          .bodyJson()
          .extractingPath("$.items[0].report.reportType")
          .isEqualTo("spoiler");
      assertThat(report).bodyJson().extractingPath("$.items[0].report.lang").isEqualTo("ko");

      assertThat(get("/v1/inquiries?category=other"))
          .bodyJson()
          .extractingPath("$.items[0].report")
          .isNull();
    }
  }

  @Nested
  @DisplayName("제출자 표시")
  class SubmitterDisplay {

    @Test
    @DisplayName("활성 회원은 uid·이름·접수 당시 이메일·인증 여부를 싣는다")
    void showsActiveMember() {
      UUID uid = UUID.randomUUID();
      Member member = InquiryFixtures.insertMember(core(), uid, "김영표", "yp@example.com", true);
      InquiryFixtures.insertMemberInquiry(
          core(), "other", member.currentEmailId(), "문의", BASE_TIME);

      MvcTestResult result = get("/v1/inquiries");

      assertThat(result).bodyJson().extractingPath("$.items[0].submitter.type").isEqualTo("member");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].submitter.uid")
          .isEqualTo(uid.toString());
      assertThat(result).bodyJson().extractingPath("$.items[0].submitter.name").isEqualTo("김영표");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].submitter.email")
          .isEqualTo("yp@example.com");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].submitter.emailVerified")
          .isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.items[0].submitter.emailStatus").isNull();
    }

    @Test
    @DisplayName("탈퇴 대기 계정과 연결이 끊긴 문의는 모두 비운다")
    void hidesWithdrawnAndUnlinkedMember() {
      Member withdrawn =
          InquiryFixtures.insertMember(core(), UUID.randomUUID(), "탈퇴예정", "gone@yris.live", true);
      InquiryFixtures.insertMemberInquiry(
          core(), "other", withdrawn.currentEmailId(), "탈퇴 대기 회원 문의", BASE_TIME);
      InquiryFixtures.withdraw(core(), withdrawn.userId());

      Member purged =
          InquiryFixtures.insertMember(core(), UUID.randomUUID(), "파기됨", "purged@yris.live", true);
      InquiryFixtures.insertMemberInquiry(
          core(), "other", purged.currentEmailId(), "연결 끊긴 문의", BASE_TIME.plusMinutes(1));
      InquiryFixtures.deleteEmailRow(core(), purged.currentEmailId());

      MvcTestResult result = get("/v1/inquiries");

      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[*].submitter.type")
          .asArray()
          .containsExactly("member", "member");
      assertThat(result).bodyJson().extractingPath("$.items[0].submitter.uid").isNull();
      assertThat(result).bodyJson().extractingPath("$.items[0].submitter.email").isNull();
      assertThat(result).bodyJson().extractingPath("$.items[1].submitter.uid").isNull();
      assertThat(result).bodyJson().extractingPath("$.items[1].submitter.name").isNull();
    }

    @Test
    @DisplayName("비회원은 이메일이 있으면 present다")
    void showsVisitorEmail() {
      long inquiryId =
          InquiryFixtures.insertVisitorInquiry(core(), "partnership", "제휴 문의", BASE_TIME);
      InquiryFixtures.insertVisitorEmail(core(), inquiryId, "visitor@example.com", BASE_TIME);

      MvcTestResult result = get("/v1/inquiries");

      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].submitter.type")
          .isEqualTo("visitor");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].submitter.email")
          .isEqualTo("visitor@example.com");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].submitter.emailStatus")
          .isEqualTo("present");
    }
  }

  @Nested
  @DisplayName("상세")
  class Detail {

    @Test
    @DisplayName("목록 필드에 본문과 처리 기록을 더해 준다")
    void carriesBodyAndHandlingRecord() {
      long inquiryId =
          InquiryFixtures.insertVisitorInquiry(core(), "partnership", "제휴 제안드립니다", BASE_TIME);
      InquiryFixtures.stamp(
          core(),
          inquiryId,
          "completed",
          "admin-example",
          BASE_TIME.plusHours(1),
          BASE_TIME.plusHours(2),
          "메일로 답변함");

      MvcTestResult result = get("/v1/inquiries/" + inquiryId);

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.id").isEqualTo((int) inquiryId);
      assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("completed");
      assertThat(result).bodyJson().extractingPath("$.content").isEqualTo("제휴 제안드립니다");
      assertThat(result).bodyJson().extractingPath("$.closingNote").isEqualTo("메일로 답변함");
      assertThat(result).bodyJson().extractingPath("$.inProgressAt").isNotNull();
      assertThat(result).bodyJson().extractingPath("$.closedAt").isNotNull();
      assertThat(result).bodyJson().extractingPath("$.updatedAt").isNotNull();
      assertThat(result).bodyJson().extractingPath("$.assigneeAdminId").isEqualTo("admin-example");
    }
  }

  private Member member() {
    return InquiryFixtures.insertMember(core(), UUID.randomUUID(), "김영표", "yp@example.com", true);
  }

  private MvcTestResult get(String uri) {
    return mvc.get()
        .uri(uri)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .exchange();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private void clearCore() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }
}
