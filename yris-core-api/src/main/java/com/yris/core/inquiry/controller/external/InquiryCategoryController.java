package com.yris.core.inquiry.controller.external;

import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.inquiry.dto.api.external.request.InquiryLanguageRequest;
import com.yris.core.inquiry.dto.api.external.response.InquiryCategoryListResponse;
import com.yris.core.inquiry.dto.api.external.response.InquiryCategoryResponse;
import com.yris.core.inquiry.dto.api.external.response.InquiryFormFieldResponse;
import com.yris.core.inquiry.dto.api.external.response.InquiryFormResponse;
import com.yris.core.inquiry.dto.interdomain.query.InquiryCategoryListQuery;
import com.yris.core.inquiry.dto.interdomain.query.InquiryFormQuery;
import com.yris.core.inquiry.dto.interdomain.result.InquiryCategoryResult;
import com.yris.core.inquiry.dto.interdomain.result.InquiryFormResult;
import com.yris.core.inquiry.service.InquiryCategoryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 회원 문의 창구의 조회 경계 — 무엇을 물을 수 있고 무엇을 채워야 하는가.
 *
 * <p>{@code @AuthenticatedUser} 파라미터를 쓰지 않으면서 선언하는 것은 그 자체가 인증 게이트이기 때문이다 — 토큰이 없으면 핸들러가 호출되지 않는다.
 * 로그인한 사람의 화면이 로그인 상태에서 열린다는 것이 계약이다.
 *
 * <p>두 조회 모두 경로를 회원으로 표시해 넘긴다. 오늘은 그 값이 답을 바꾸지 않지만(창구가 전부 두 경로에 열려 있다), 회원 전용 창구가 생기면 이 경로만 그것을 본다.
 */
@RestController
@RequiredArgsConstructor
public class InquiryCategoryController {

  private final InquiryCategoryService inquiryCategoryService;

  @GetMapping("/v1/inquiry-categories")
  InquiryCategoryListResponse list(
      @AuthenticatedUser Long userId, @Valid InquiryLanguageRequest request) {
    return new InquiryCategoryListResponse(
        inquiryCategoryService.list(new InquiryCategoryListQuery(request.lang(), false)).stream()
            .map(InquiryCategoryController::toResponse)
            .toList());
  }

  @GetMapping("/v1/inquiry-categories/{slug}/form")
  InquiryFormResponse form(
      @AuthenticatedUser Long userId,
      @PathVariable String slug,
      @Valid InquiryLanguageRequest request) {
    return toResponse(
        inquiryCategoryService.formDefinition(new InquiryFormQuery(slug, request.lang(), false)));
  }

  static InquiryCategoryResponse toResponse(InquiryCategoryResult result) {
    return new InquiryCategoryResponse(
        result.slug(), result.label(), result.description(), result.displayOrder());
  }

  static InquiryFormResponse toResponse(InquiryFormResult result) {
    return new InquiryFormResponse(
        result.slug(),
        result.fields().stream()
            .map(
                field ->
                    new InquiryFormFieldResponse(
                        field.name(),
                        field.kind(),
                        field.required(),
                        field.maxLength(),
                        field.options()))
            .toList());
  }
}
