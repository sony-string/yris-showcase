package com.yris.admin.inquiry.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.core.entity.Inquiry;
import com.yris.admin.crossdb.core.entity.InquiryEntityFixtures;
import com.yris.admin.crossdb.core.entity.InquiryStatus;
import com.yris.admin.crossdb.core.repository.InquiryRepository;
import com.yris.admin.inquiry.exception.InquiryException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 전이표 — 무엇이 통과하고 무엇이 409인가.
 *
 * <p>잠금·트랜잭션은 통합 테스트가 실 DB 위에서 보고, 여기서는 <strong>판정</strong>만 본다. 두 축(현재 상태 × 수행자가 담당자인가)이 전부 조합되는지를
 * 이 계층에서 고정한다.
 */
@ExtendWith(MockitoExtension.class)
class InquiryRecordWriterTest {

  private static final long INQUIRY_ID = 7L;
  private static final String ADMIN_A = "admin-a";
  private static final String ADMIN_B = "admin-b";
  private static final Instant NOW = Instant.parse("2026-09-15T00:00:00Z");
  private static final Instant EARLIER = Instant.parse("2026-09-14T00:00:00Z");

  @Mock private InquiryRepository inquiryRepository;

  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

  private InquiryRecordWriter writer() {
    return new InquiryRecordWriter(inquiryRepository, clock);
  }

  @Nested
  @DisplayName("허용되는 전이")
  class Allowed {

    @Test
    @DisplayName("접수를 처리중으로 바꾸면 수행자가 담당자가 되고 시작 시각이 찍힌다")
    void startsProgress() {
      Inquiry inquiry = givenInquiry(InquiryEntityFixtures.received(INQUIRY_ID));

      writer().transition(INQUIRY_ID, InquiryStatus.IN_PROGRESS, null, ADMIN_A);

      assertThat(inquiry)
          .extracting(Inquiry::getStatus, Inquiry::getAssigneeAdminId, Inquiry::getInProgressAt)
          .containsExactly(InquiryStatus.IN_PROGRESS, ADMIN_A, NOW);
      assertThat(inquiry.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("담당자가 종결하면 종결 시각과 메모가 찍힌다")
    void closesAsAssignee() {
      Inquiry inquiry =
          givenInquiry(InquiryEntityFixtures.inProgress(INQUIRY_ID, ADMIN_A, EARLIER));

      writer().transition(INQUIRY_ID, InquiryStatus.COMPLETED, "답변 보냄", ADMIN_A);

      assertThat(inquiry)
          .extracting(Inquiry::getStatus, Inquiry::getClosedAt, Inquiry::getClosingNote)
          .containsExactly(InquiryStatus.COMPLETED, NOW, "답변 보냄");
      assertThat(inquiry.getInProgressAt()).as("시작 시각은 그대로다").isEqualTo(EARLIER);
    }

    @Test
    @DisplayName("담당자의 같은 상태 재요청은 스탬프를 바꾸지 않는다")
    void acceptsRetryFromAssignee() {
      Inquiry inquiry =
          givenInquiry(InquiryEntityFixtures.inProgress(INQUIRY_ID, ADMIN_A, EARLIER));

      writer().transition(INQUIRY_ID, InquiryStatus.IN_PROGRESS, null, ADMIN_A);

      assertThat(inquiry.getInProgressAt()).isEqualTo(EARLIER);
      assertThat(inquiry.getUpdatedAt()).as("바꾼 것이 없으므로 갱신 시각도 그대로다").isNull();
    }
  }

  @Nested
  @DisplayName("거절되는 전이")
  class Rejected {

    @Test
    @DisplayName("접수에서 바로 종결로는 갈 수 없다")
    void rejectsSkippingProgress() {
      givenInquiry(InquiryEntityFixtures.received(INQUIRY_ID));

      assertConflict(InquiryStatus.COMPLETED, ADMIN_A, "received", null);
    }

    @Test
    @DisplayName("종결된 문의를 처리중으로 되돌릴 수 없다")
    void rejectsReopening() {
      givenInquiry(InquiryEntityFixtures.closed(INQUIRY_ID, ADMIN_A, EARLIER));

      assertConflict(InquiryStatus.IN_PROGRESS, ADMIN_A, "completed", ADMIN_A);
    }

    @Test
    @DisplayName("담당자가 아닌 어드민은 종결할 수 없다")
    void rejectsClosingByAnotherAdmin() {
      givenInquiry(InquiryEntityFixtures.inProgress(INQUIRY_ID, ADMIN_A, EARLIER));

      assertConflict(InquiryStatus.NO_REPLY_NEEDED, ADMIN_B, "in-progress", ADMIN_A);
    }

    @Test
    @DisplayName("담당자가 아닌 어드민의 같은 상태 요청도 409다")
    void rejectsRetryFromAnotherAdmin() {
      givenInquiry(InquiryEntityFixtures.inProgress(INQUIRY_ID, ADMIN_A, EARLIER));

      assertConflict(InquiryStatus.IN_PROGRESS, ADMIN_B, "in-progress", ADMIN_A);
    }

    @Test
    @DisplayName("없는 문의는 404다")
    void rejectsUnknownInquiry() {
      given(inquiryRepository.findByIdForUpdate(INQUIRY_ID)).willReturn(Optional.empty());

      assertThatThrownBy(
              () -> writer().transition(INQUIRY_ID, InquiryStatus.IN_PROGRESS, null, ADMIN_A))
          .isInstanceOf(InquiryException.class)
          .extracting(thrown -> ((InquiryException) thrown).getErrorCode())
          .isEqualTo(ErrorCode.INQUIRY_NOT_FOUND);
    }

    private void assertConflict(
        InquiryStatus requested, String actor, String currentStatus, String assignee) {
      assertThatThrownBy(() -> writer().transition(INQUIRY_ID, requested, null, actor))
          .isInstanceOf(InquiryException.class)
          .satisfies(
              thrown -> {
                InquiryException exception = (InquiryException) thrown;
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INQUIRY_STATUS_CONFLICT);
                // 화면이 «누가 처리 중인지»를 그 자리에서 보여 주려면 확장 필드가 있어야 한다.
                assertThat(exception.getProperties())
                    .containsEntry("currentStatus", currentStatus)
                    .containsEntry("assigneeAdminId", assignee);
              });
    }
  }

  private Inquiry givenInquiry(Inquiry inquiry) {
    given(inquiryRepository.findByIdForUpdate(INQUIRY_ID)).willReturn(Optional.of(inquiry));
    return inquiry;
  }
}
