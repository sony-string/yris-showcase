package com.yris.core.inquiry;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.inquiry.service.VisitorEmailPurgeJob;
import com.yris.core.support.InquiryIntegrationTestSupport;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 파기 잡 — 보관 기간이 지난 회신 이메일만 지우고 문의는 남긴다.
 *
 * <p>경계 바로 양쪽(3년 1초 전·3년 안)을 함께 넣는다. 한쪽만 넣으면 «전부 지움»과 «아무것도 안 지움» 둘 다 통과한다.
 */
class VisitorEmailPurgeIntegrationTest extends InquiryIntegrationTestSupport {

  @Autowired private VisitorEmailPurgeJob visitorEmailPurgeJob;

  @Test
  @DisplayName("3년이 지난 회신 이메일만 지우고 문의 행은 둘 다 남긴다")
  void purgesOnlyExpiredReplyEmails() {
    Instant now = Instant.now();
    Instant expired =
        now.atZone(ZoneOffset.UTC).minusYears(3).toInstant().minus(Duration.ofSeconds(1));
    long oldInquiry = insertVisitorInquiry();
    long recentInquiry = insertVisitorInquiry();
    insertVisitorEmail(oldInquiry, "old@example.com", expired);
    insertVisitorEmail(recentInquiry, "recent@example.com", now.minus(Duration.ofDays(1)));

    visitorEmailPurgeJob.purgeExpiredVisitorEmails();

    assertThat(visitorEmailRows())
        .extracting(row -> row.get("email"))
        .containsExactly("recent@example.com");
    assertThat(inquiryRows()).hasSize(2);
  }

  private long insertVisitorInquiry() {
    return jdbcTemplate.queryForObject(
        """
        insert into inquiry (category_id, submitter_type, content)
        values (?, 'visitor', '내용') returning id
        """,
        Long.class,
        categoryIdOf("other"));
  }
}
