package com.yris.core.inquiry.controller.external;

import com.yris.core.common.security.AuthenticatedUser;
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
 * 회원 접수 경계.
 *
 * <p>본문을 {@code JsonNode} 로 받는 것은 경로의 slug 가 <b>판별자</b>이기 때문이다: 어떤 변형으로 읽을지는 카테고리 행을 봐야 정해지고, 그 판정은
 * 컨트롤러가 인자를 바인딩하기 전에는 할 수 없다. 읽기·검증은 {@link InquirySubmissionReader} 가 한다.
 */
@RestController
@RequiredArgsConstructor
public class InquiryController {

  private final InquiryCategoryService inquiryCategoryService;
  private final InquirySubmissionService inquirySubmissionService;
  private final InquirySubmissionReader submissionReader;

  /**
   * 접수 — 응답에 본문이 없다.
   *
   * <p>생성 성공에 식별자를 싣는 것이 이 서버의 관례지만(FE 가 후속 조회·라우팅에 쓴다는 근거) 접수에는 그 후속이 없다. 문의를 번호로 조회하는 창구가 없고, 완료
   * 화면도 번호를 보여 주지 않는다 — 번호를 주면 그 번호로 진행을 조회할 수 있다고 읽힌다.
   *
   * <p>그리고 본문이 없어야 <b>접수된 응답과 접수되지 않은 응답이 같아진다</b>. 허니팟에 걸린 요청도 한도에 걸린 요청도 같은 빈 200 을 받으므로 응답을 뜯어
   * 봐도 무엇이 저장됐는지 알 수 없다. 번호를 실으면 그 값의 유무·증가 속도가 곧 그 답이 된다.
   */
  @PostMapping("/v1/inquiries/{slug}")
  void submit(
      @AuthenticatedUser Long userId, @PathVariable String slug, @RequestBody JsonNode body) {
    InquiryFormTypeResult formType =
        inquiryCategoryService.openFormType(new InquiryFormQuery(slug, null, false));
    InquirySubmissionRequest request = submissionReader.readMember(body, formType.formType(), slug);

    inquirySubmissionService.submitMember(
        new SubmitInquiryCommand(slug, userId, null, submissionReader.toContent(request)));
  }
}
