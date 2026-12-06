package com.yris.core.inquiry;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.InquiryIntegrationTestSupport;
import com.yris.core.testsupport.CapturedUsageEvents;
import com.yris.core.testsupport.CapturedUsageEvents.Event;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 문의 접수 이용 사건 — 커밋된 접수만, 요청 스레드에서, 분류와 제출자 종류만. */
class InquiryUsageEventIntegrationTest extends InquiryIntegrationTestSupport {

  private static final String PARTNERSHIP_BODY =
      "{\"title\":\"제휴 제안 제목\",\"content\":\"제휴 본문 내용\",\"replyEmail\":\"visitor@example.com\",\"extra\":\"\"}";

  private CapturedUsageEvents events;

  @BeforeEach
  void startCapture() {
    events = CapturedUsageEvents.start();
  }

  @AfterEach
  void stopCapture() {
    events.close();
    repairVisitorEmailInsert();
  }

  @Test
  @DisplayName("케이스 51 — 회원·비회원 접수 커밋마다 inquiry/submit 한 건이고 제목·본문·이메일 없이 요청 스레드에서 남는다")
  void recordsCommittedSubmissions() {
    String accessToken = memberAccessToken();
    events.clear();

    assertThat(
            submitAsMember(
                "anime-request", "{\"requestedAnimeTitle\":\"원피스\",\"extra\":\"\"}", accessToken))
        .hasStatusOk();
    assertThat(submitAsVisitor("partnership", PARTNERSHIP_BODY, "203.0.113.51")).hasStatusOk();

    List<Event> submitted = events.of("inquiry.submit");
    assertThat(submitted).hasSize(2);
    assertThat(submitted.get(0).fields())
        .containsEntry("category_slug", "anime-request")
        .containsEntry("submitter_type", "member")
        .containsEntry("logged_in", true);
    assertThat(submitted.get(1).fields())
        .containsEntry("category_slug", "partnership")
        .containsEntry("submitter_type", "visitor")
        .containsEntry("logged_in", false);
    assertThat(submitted)
        .allSatisfy(
            event -> {
              assertThat(event.thread()).isEqualTo(Thread.currentThread().getName());
              assertThat(event.fields().toString())
                  .doesNotContain(
                      "원피스", "제휴 제안 제목", "제휴 본문 내용", "visitor@example.com", "member@example.com");
            });
  }

  @Test
  @DisplayName("케이스 52 — 허니팟에 걸리거나 트랜잭션이 되돌려진 접수는 사건이 없다")
  void recordsNothingWithoutCommit() {
    submitAsVisitor(
        "partnership",
        "{\"title\":\"t\",\"content\":\"c\",\"replyEmail\":\"v@example.com\",\"extra\":\"bot\"}",
        "203.0.113.52");
    breakVisitorEmailInsert();
    assertThat(submitAsVisitor("partnership", PARTNERSHIP_BODY, "203.0.113.53")).hasFailed();

    assertThat(inquiryRows()).isEmpty();
    assertThat(events.of("inquiry.submit")).isEmpty();
  }
}
