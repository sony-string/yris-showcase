package com.yris.core.inquiry.controller.external;

import com.yris.core.inquiry.dto.api.external.request.InquiryLanguageRequest;
import com.yris.core.inquiry.dto.api.external.response.InquiryCategoryListResponse;
import com.yris.core.inquiry.dto.api.external.response.InquiryFormResponse;
import com.yris.core.inquiry.dto.interdomain.query.InquiryCategoryListQuery;
import com.yris.core.inquiry.dto.interdomain.query.InquiryFormQuery;
import com.yris.core.inquiry.service.InquiryCategoryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 비회원 문의 창구의 조회 경계 — 인증이 없다.
 *
 * <p>목록은 비회원에게 열리지 않은 카테고리까지 싣는다(개방 여부를 값으로 알려 준다). 폼 정의는 반대로 열린 카테고리만 준다 — 화면이 채울 수 없는 폼을 받아 갈 이유가
 * 없고, 닫힌 카테고리의 폼 구성이 응답으로 나가지도 않는다.
 */
@RestController
@RequiredArgsConstructor
public class VisitorInquiryCategoryController {

  private final InquiryCategoryService inquiryCategoryService;

  @GetMapping("/v1/visitors/inquiry-categories")
  InquiryCategoryListResponse list(@Valid InquiryLanguageRequest request) {
    return new InquiryCategoryListResponse(
        inquiryCategoryService.list(new InquiryCategoryListQuery(request.lang(), true)).stream()
            .map(InquiryCategoryController::toResponse)
            .toList());
  }

  @GetMapping("/v1/visitors/inquiry-categories/{slug}/form")
  InquiryFormResponse form(@PathVariable String slug, @Valid InquiryLanguageRequest request) {
    return InquiryCategoryController.toResponse(
        inquiryCategoryService.formDefinition(new InquiryFormQuery(slug, request.lang(), true)));
  }
}
