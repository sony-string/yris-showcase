package com.yris.core.inquiry.controller.external;

import com.yris.core.inquiry.dto.api.external.request.InquirySubmissionRequest;
import com.yris.core.inquiry.dto.interdomain.command.SubmitInquiryCommand;
import com.yris.core.inquiry.dto.interdomain.query.InquiryFormQuery;
import com.yris.core.inquiry.dto.interdomain.result.InquiryFormTypeResult;
import com.yris.core.inquiry.service.InquiryCategoryService;
import com.yris.core.inquiry.service.InquirySubmissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * 비회원 접수 경계 — 인증 대신 레이트리밋과 허니팟이 남용을 막는다.
 *
 * <p>회신 이메일은 카테고리가 필수로 정한 경우에만 요구한다. 넣지 않으면 답장을 받지 못할 뿐 접수는 성립한다 — 저작권 신고처럼 연락처를 남기고 싶지 않은 문의가 있기
 * 때문이다.
 */
@RestController
@RequiredArgsConstructor
public class VisitorInquiryController {

  private final InquiryCategoryService inquiryCategoryService;
  private final InquirySubmissionService inquirySubmissionService;
  private final InquirySubmissionReader submissionReader;

  /** 접수 — 회원 경로와 같은 이유로 응답에 본문이 없다(접수된 응답과 접수되지 않은 응답이 같아야 한다). */
  @PostMapping("/v1/visitors/inquiries/{slug}")
  void submit(@PathVariable String slug, @RequestBody JsonNode body) {
    InquiryFormTypeResult formType =
        inquiryCategoryService.openFormType(new InquiryFormQuery(slug, null, true));
    InquirySubmissionRequest request =
        submissionReader.readVisitor(
            body, formType.formType(), slug, formType.visitorEmailRequired());

    inquirySubmissionService.submitVisitor(
        new SubmitInquiryCommand(
            slug, null, request.replyEmail(), submissionReader.toContent(request)));
  }
}
