package com.yris.core.inquiry.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.guide.dto.interdomain.result.ReportTargetResult;
import com.yris.core.guide.service.ReportTargetService;
import com.yris.core.inquiry.dto.interdomain.command.SubmitInquiryCommand;
import com.yris.core.inquiry.entity.Inquiry;
import com.yris.core.inquiry.entity.InquiryFixtures;
import com.yris.core.inquiry.repository.InquiryCategoryRepository;
import com.yris.core.users.dto.interdomain.result.CurrentEmailResult;
import com.yris.core.users.service.UserService;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 접수가 서기 전에 확인하는 것들 — 받을 수 있는 카테고리인가, 신고 회차가 실재하는가, 회신처가 있는가.
 *
 * <p>세 판정이 전부 쓰기 전에 끝난다는 것이 이 서비스의 계약이라, 실패했을 때 <b>쓰기가 호출되지 않는지</b>까지 본다.
 */
@ExtendWith(MockitoExtension.class)
class InquirySubmissionServiceTest {

  private static final Long USER_ID = 42L;

  @Mock private InquiryCategoryRepository categoryRepository;
  @Mock private ReportTargetService reportTargetService;
  @Mock private UserService userService;
  @Mock private InquiryRegistrationService registrationService;

  private InquirySubmissionService submissionService;

  @org.junit.jupiter.api.BeforeEach
  void setUp() {
    submissionService =
        new InquirySubmissionService(
            categoryRepository, reportTargetService, userService, registrationService);
  }

  @Nested
  @DisplayName("카테고리 판정")
  class CategoryGate {

    @Test
    @DisplayName("없는 카테고리면 400으로 끊고 쓰지 않는다")
    void rejectsUnknownCategory() {
      given(categoryRepository.findBySlug("ghost")).willReturn(Optional.empty());

      assertThatThrownBy(() -> submissionService.submitMember(command("ghost", null)))
          .isInstanceOf(InvalidRequestException.class);
      verify(registrationService, never()).record(any(), any(), any());
    }

    @Test
    @DisplayName("숨긴 카테고리도 400이다")
    void rejectsHiddenCategory() {
      given(categoryRepository.findBySlug("other"))
          .willReturn(Optional.of(InquiryFixtures.category("other", "free-text", false, true)));

      assertThatThrownBy(() -> submissionService.submitMember(command("other", null)))
          .isInstanceOf(InvalidRequestException.class);
    }

    // 오늘 시드는 여섯 창구가 전부 비회원에게 열려 있다 — 비회원 경로가 막는 것도 숨김 하나뿐이다.
    @Test
    @DisplayName("비회원 경로도 숨긴 카테고리는 400이고 열린 창구는 받는다")
    void visitorPathRejectsHidden() {
      given(categoryRepository.findBySlug("bug-report"))
          .willReturn(
              Optional.of(InquiryFixtures.category("bug-report", "free-text", false, true)));

      assertThatThrownBy(() -> submissionService.submitVisitor(command("bug-report", null)))
          .isInstanceOf(InvalidRequestException.class);

      given(categoryRepository.findBySlug("bug-report"))
          .willReturn(
              Optional.of(InquiryFixtures.category("bug-report", "free-text", false, false)));
      given(registrationService.record(any(), any(), any())).willReturn(1L);

      submissionService.submitVisitor(command("bug-report", null));

      verify(registrationService).record(any(), any(), any());
    }

    // 목록에 안 뜨는 창구를 주소로 직접 부르는 요청이 이 자리에서 막힌다 — 경계의 판정은 본문을
    // 읽기 위한 것이라 저장 경로의 방어가 되지 못한다.
    @Test
    @DisplayName("회원 전용 창구는 비회원 경로에서만 400이고 회원 경로는 받는다")
    void visitorPathRejectsMemberOnlyCategory() {
      given(categoryRepository.findBySlug("account-closure"))
          .willReturn(
              Optional.of(InquiryFixtures.category("account-closure", "free-text", null, false)));

      assertThatThrownBy(() -> submissionService.submitVisitor(command("account-closure", null)))
          .isInstanceOf(InvalidRequestException.class);
      verify(registrationService, never()).record(any(), any(), any());

      given(userService.findCurrentEmail(any()))
          .willReturn(Optional.of(new CurrentEmailResult(9L)));
      given(registrationService.record(any(), any(), any())).willReturn(1L);

      submissionService.submitMember(command("account-closure", null));

      verify(registrationService).record(any(), any(), any());
    }
  }

  @Nested
  @DisplayName("신고 회차")
  class ReportTarget {

    @Test
    @DisplayName("해석에 실패하면 사유를 나누지 않고 400이다")
    void rejectsUnresolvableTarget() {
      given(categoryRepository.findBySlug("guide-error-report"))
          .willReturn(
              Optional.of(
                  InquiryFixtures.category(
                      "guide-error-report", "guide-error-report", false, false)));
      given(reportTargetService.resolve(any())).willReturn(Optional.empty());

      assertThatThrownBy(
              () -> submissionService.submitMember(command("guide-error-report", report())))
          .isInstanceOf(InvalidRequestException.class);
      verify(registrationService, never()).record(any(), any(), any());
    }

    @Test
    @DisplayName("해석되면 회차 id와 작품 제목을 각각 본문·알림으로 넘긴다")
    void passesResolvedTarget() {
      given(categoryRepository.findBySlug("guide-error-report"))
          .willReturn(
              Optional.of(
                  InquiryFixtures.category(
                      "guide-error-report", "guide-error-report", false, false)));
      given(reportTargetService.resolve(any()))
          .willReturn(Optional.of(new ReportTargetResult(77L, "진격의 거인")));
      given(userService.findCurrentEmail(any()))
          .willReturn(Optional.of(new CurrentEmailResult(9L)));
      given(registrationService.record(any(), any(), any())).willReturn(1L);

      submissionService.submitMember(command("guide-error-report", report()));

      ArgumentCaptor<Inquiry> inquiry = ArgumentCaptor.forClass(Inquiry.class);
      ArgumentCaptor<InquirySubmittedEvent.Report> notified =
          ArgumentCaptor.forClass(InquirySubmittedEvent.Report.class);
      verify(registrationService).record(inquiry.capture(), any(), notified.capture());
      assertThat(inquiry.getValue().getEpisodeId()).isEqualTo(77L);
      assertThat(inquiry.getValue().getUserEmailId()).isEqualTo(9L);
      assertThat(notified.getValue().animeTitleKo()).isEqualTo("진격의 거인");
    }
  }

  @Nested
  @DisplayName("회신처")
  class ReplyTarget {

    @Test
    @DisplayName("활성 계정에 현재 이메일 행이 없으면 계정 내부 id만 담아 실패한다")
    void failsWithoutCurrentEmailRow() {
      given(categoryRepository.findBySlug("other"))
          .willReturn(Optional.of(InquiryFixtures.openCategory()));
      given(userService.findCurrentEmail(any())).willReturn(Optional.empty());

      assertThatThrownBy(() -> submissionService.submitMember(command("other", null)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("userId=42")
          .hasMessageNotContaining("@");
      verify(registrationService, never()).record(any(), any(), any());
    }

    @Test
    @DisplayName("비회원 접수는 회신 이메일을 그대로 넘긴다")
    void passesVisitorReplyEmail() {
      given(categoryRepository.findBySlug("other"))
          .willReturn(Optional.of(InquiryFixtures.openCategory()));
      given(registrationService.record(any(), any(), any())).willReturn(1L);

      submissionService.submitVisitor(
          new SubmitInquiryCommand(
              "other",
              null,
              "visitor@example.com",
              new SubmitInquiryCommand.Content(null, "내용", null, null)));

      verify(registrationService)
          .record(any(), org.mockito.ArgumentMatchers.eq("visitor@example.com"), any());
    }
  }

  private static SubmitInquiryCommand command(String slug, SubmitInquiryCommand.Report report) {
    return new SubmitInquiryCommand(
        slug, USER_ID, null, new SubmitInquiryCommand.Content(null, "내용", null, report));
  }

  private static SubmitInquiryCommand.Report report() {
    return new SubmitInquiryCommand.Report(1L, 1, 5, "spoiler", "timeline", "ko");
  }
}
