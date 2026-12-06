package com.yris.admin.inquiry.controller.external;

import com.yris.admin.inquiry.dto.api.external.response.InquiryCategoryListResponse;
import com.yris.admin.inquiry.dto.api.external.response.InquiryCategoryRowResponse;
import com.yris.admin.inquiry.service.InquiryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 문의 카테고리 목록 — 목록 필터의 선택지 원천.
 *
 * <p>사용자 쪽 목록과 달리 <strong>숨긴 카테고리까지</strong> 낸다. 숨김은 새 접수를 막는 값이고 기존 문의는 그대로 처리해야 하므로, 어드민은 그 카테고리로
 * 걸러 볼 수 있어야 한다.
 *
 * <p>접수 서버를 호출하지 않고 {@code yris_core}를 직접 읽는다 — 서비스 간 사본을 두지 않는 것이 데이터 경계 규범이다.
 */
@RestController
public class InquiryCategoryController {

  private final InquiryService inquiryService;

  public InquiryCategoryController(InquiryService inquiryService) {
    this.inquiryService = inquiryService;
  }

  @GetMapping("/v1/inquiry-categories")
  public InquiryCategoryListResponse categories() {
    return new InquiryCategoryListResponse(
        inquiryService.categories().items().stream()
            .map(
                category ->
                    new InquiryCategoryRowResponse(
                        category.slug(),
                        category.label(),
                        category.hidden(),
                        category.displayOrder()))
            .toList());
  }
}
