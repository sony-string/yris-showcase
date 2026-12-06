package com.yris.core.inquiry;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.inquiry.service.InquiryNotifier;
import com.yris.core.support.InquiryIntegrationTestSupport;
import com.yris.core.support.SlackWebhookStub;
import com.yris.core.testsupport.CapturedLogs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 접수 알림 — 커밋된 접수만 나가고, 나간 내용에 개인정보가 없으며, 실패해도 접수는 성립한다.
 *
 * <p>알림은 응답 경로 밖에서 도는 비동기라 단언 전에 발송을 기다린다. 기다림이 필요하다는 사실 자체가 계약의 일부다 — 접수 응답은 Slack 왕복을 기다리지 않는다.
 */
class InquiryNotificationIntegrationTest extends InquiryIntegrationTestSupport {

  @Test
  @DisplayName("접수가 커밋되면 요약 한 통을 보내고 이메일·본문 전문은 싣지 않는다")
  void sendsSummaryWithoutPersonalData() {
    MvcTestResult result =
        submitAsVisitor(
            "partnership",
            """
            {"title":"제휴 제안드립니다","content":"본문 전문은 알림에 실리지 않아야 한다",
             "replyEmail":"visitor@example.com","extra":""}
            """,
            "203.0.113.20");

    assertThat(result).hasStatusOk();
    waitFor(() -> !SlackWebhookStub.received().isEmpty());

    assertThat(SlackWebhookStub.received()).hasSize(1);
    String payload = SlackWebhookStub.received().getFirst();
    assertThat(payload)
        .contains("제휴 문의")
        .contains("제휴 제안드립니다")
        .contains("비회원")
        .contains("어드민에서 보기")
        .doesNotContain("visitor@example.com")
        .doesNotContain("본문 전문은 알림에 실리지 않아야 한다");
    // 신고가 아니면 작품 필드가 붙지 않는다.
    assertThat(payload).doesNotContain("시즌");
  }

  @Test
  @DisplayName("신고 접수의 알림에는 작품·시즌·회차와 목차·유형이 붙는다")
  void addsReportFields() {
    String accessToken = memberAccessToken();
    long animeId = animeAxis.anime("진격의 거인", 1, 5);

    assertThat(
            submitAsMember(
                "guide-error-report",
                """
                {"content":"5화 타임라인이 이상해요","animeId":%d,"seasonNumber":1,"episodeNumber":5,
                 "reportType":"spoiler","blockType":"timeline","lang":"ko","extra":""}
                """
                    .formatted(animeId),
                accessToken))
        .hasStatusOk();
    waitFor(() -> !SlackWebhookStub.received().isEmpty());

    assertThat(SlackWebhookStub.received().getFirst())
        .contains("가이드 오류 신고")
        .contains("진격의 거인 · 시즌 1 · 5화")
        .contains("timeline · spoiler")
        .contains("회원");
  }

  @Test
  @DisplayName("발송이 실패하면 한 번 더 시도하고 실패 로그만 남긴다 — 접수는 그대로 성립한다")
  void retriesOnceAndLogsFailure() {
    SlackWebhookStub.failNext(2);

    try (CapturedLogs logs = CapturedLogs.of(InquiryNotifier.class)) {
      MvcTestResult result =
          submitAsVisitor("other", "{\"content\":\"내용\",\"extra\":\"\"}", "203.0.113.21");

      assertThat(result).hasStatusOk();
      waitFor(() -> SlackWebhookStub.received().size() >= 2 && !logs.errors().isEmpty());

      assertThat(SlackWebhookStub.received()).hasSize(2);
      assertThat(logs.errors())
          .singleElement()
          .asString()
          .contains("inquiry.notify.failed", "attempts=2");
    }
    assertThat(inquiryRows()).hasSize(1);
  }

  @Test
  @DisplayName("접수가 되돌려지면 알림도 나가지 않는다")
  void sendsNothingWhenSubmissionRollsBack() {
    breakVisitorEmailInsert();
    try {
      assertThat(
              submitAsVisitor(
                  "partnership",
                  "{\"title\":\"제목\",\"content\":\"내용\",\"replyEmail\":\"visitor@example.com\",\"extra\":\"\"}",
                  "203.0.113.22"))
          .hasFailed();
    } finally {
      repairVisitorEmailInsert();
    }

    // 커밋 뒤에만 받는 구조라 「접수는 없었는데 알림만 간」 상태가 생기지 않는다.
    waitFor(() -> !SlackWebhookStub.received().isEmpty());
    assertThat(SlackWebhookStub.received()).isEmpty();
  }
}
