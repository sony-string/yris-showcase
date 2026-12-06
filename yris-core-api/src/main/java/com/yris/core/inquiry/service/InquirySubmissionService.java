package com.yris.core.inquiry.service;

import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.guide.dto.interdomain.query.ReportTargetQuery;
import com.yris.core.guide.dto.interdomain.result.ReportTargetResult;
import com.yris.core.guide.service.ReportTargetService;
import com.yris.core.inquiry.dto.interdomain.command.SubmitInquiryCommand;
import com.yris.core.inquiry.dto.interdomain.result.InquirySubmissionResult;
import com.yris.core.inquiry.entity.Inquiry;
import com.yris.core.inquiry.entity.InquiryCategory;
import com.yris.core.inquiry.repository.InquiryCategoryRepository;
import com.yris.core.users.dto.interdomain.query.CurrentEmailQuery;
import com.yris.core.users.dto.interdomain.result.CurrentEmailResult;
import com.yris.core.users.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 접수의 조율 — 카테고리 판정, 신고 회차 해석, 회신처 확보를 마친 뒤 쓰기를 넘긴다.
 *
 * <p>트랜잭션이 여기 없다: 앞의 세 단계는 읽기이고 그중 하나라도 실패하면 접수가 서지 않으므로, 쓰기 트랜잭션은 마지막 단계에서만 열린다.
 *
 * <p>회원·비회원의 진입 메서드를 나눈 것은 경로가 곧 제출자 종류이기 때문이다 — 한 메서드에 합치고 값으로 갈면 「회원인데 계정이 없는」 조합이 표현 가능해진다.
 */
@Service
@RequiredArgsConstructor
public class InquirySubmissionService {

  private final InquiryCategoryRepository categoryRepository;
  private final ReportTargetService reportTargetService;
  private final UserService userService;
  private final InquiryRegistrationService registrationService;

  /** 회원 접수 — 회신처는 그 계정의 현재 이메일 행이다. */
  public InquirySubmissionResult submitMember(SubmitInquiryCommand command) {
    InquiryCategory category = open(command.categorySlug(), false);
    ReportTargetResult target = resolveReportTarget(command);
    Long userEmailId =
        userService
            .findCurrentEmail(new CurrentEmailQuery(command.userId()))
            .map(CurrentEmailResult::userEmailId)
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "활성 계정의 현재 이메일 행이 없습니다 — userId=%d".formatted(command.userId())));

    Inquiry inquiry = Inquiry.member(category, userEmailId, body(command, target));
    return new InquirySubmissionResult(
        registrationService.record(inquiry, null, report(command, target)));
  }

  /** 비회원 접수 — 회신 주소는 문의와 한 트랜잭션에서 저장되고 수명은 따로다. */
  public InquirySubmissionResult submitVisitor(SubmitInquiryCommand command) {
    InquiryCategory category = open(command.categorySlug(), true);
    ReportTargetResult target = resolveReportTarget(command);

    Inquiry inquiry = Inquiry.visitor(category, body(command, target));
    return new InquirySubmissionResult(
        registrationService.record(inquiry, command.replyEmail(), report(command, target)));
  }

  /**
   * 그 경로가 받을 수 있는 카테고리인가 — 없거나 숨겨졌거나 그 경로에 열려 있지 않으면 400이다.
   *
   * <p>404 가 아닌 이유: 폼을 받은 뒤 카테고리가 숨겨지는 경우가 이 경로의 정상 실패이고, 그때 보낸 값은 더 이상 유효하지 않은 입력이다.
   *
   * <p>경계에서 이미 같은 판정을 했는데도 여기서 다시 보는 것은, 그 판정이 본문을 읽기 위한 것이라 저장 경로의 방어가 되지 못하기 때문이다 — 목록에 없는 창구를
   * 주소로 직접 부르는 요청은 이 자리에서 막힌다.
   */
  private InquiryCategory open(String slug, boolean visitorPath) {
    return categoryRepository
        .findBySlug(slug)
        .filter(visitorPath ? InquiryCategory::isOpenToVisitor : InquiryCategory::isOpen)
        .orElseThrow(() -> new InvalidRequestException("접수할 수 없는 문의 카테고리입니다."));
  }

  /**
   * 신고 회차 해석 — 실패 사유를 나누지 않는다.
   *
   * <p>작품이 없든 닫혀 있든 회차 번호가 축에 없든 같은 400 이다. 사유를 갈라 주면 공개하지 않은 작품·회차의 존재가 신고 폼으로 확인된다.
   */
  private ReportTargetResult resolveReportTarget(SubmitInquiryCommand command) {
    SubmitInquiryCommand.Report report = command.content().report();
    if (report == null) {
      return null;
    }
    return reportTargetService
        .resolve(
            new ReportTargetQuery(report.animeId(), report.seasonNumber(), report.episodeNumber()))
        .orElseThrow(() -> new InvalidRequestException("신고할 수 없는 회차입니다."));
  }

  private Inquiry.Body body(SubmitInquiryCommand command, ReportTargetResult target) {
    SubmitInquiryCommand.Content content = command.content();
    SubmitInquiryCommand.Report report = content.report();
    return new Inquiry.Body(
        content.title(),
        content.content(),
        content.requestedAnimeTitle(),
        target == null ? null : target.episodeId(),
        report == null ? null : report.blockType(),
        report == null ? null : report.reportType(),
        report == null ? null : report.lang());
  }

  /** 알림 요약의 신고 부분 — 작품 제목은 해석 결과에서, 좌표·분류는 요청에서 온다. */
  private InquirySubmittedEvent.Report report(
      SubmitInquiryCommand command, ReportTargetResult target) {
    SubmitInquiryCommand.Report report = command.content().report();
    if (report == null) {
      return null;
    }
    return new InquirySubmittedEvent.Report(
        target.animeTitleKo(),
        report.seasonNumber(),
        report.episodeNumber(),
        report.blockType(),
        report.reportType());
  }
}
