package com.yris.core.inquiry.service;

import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.inquiry.dto.interdomain.query.InquiryCategoryListQuery;
import com.yris.core.inquiry.dto.interdomain.query.InquiryFormQuery;
import com.yris.core.inquiry.dto.interdomain.result.InquiryCategoryResult;
import com.yris.core.inquiry.dto.interdomain.result.InquiryFormResult;
import com.yris.core.inquiry.dto.interdomain.result.InquiryFormTypeResult;
import com.yris.core.inquiry.entity.InquiryCategory;
import com.yris.core.inquiry.exception.InquiryCategoryNotFoundException;
import com.yris.core.inquiry.repository.InquiryCategoryQueryRepository;
import com.yris.core.inquiry.repository.InquiryCategoryRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 문의 창구의 메타 — 무엇을 물을 수 있고(목록) 무엇을 채워야 하는가(폼 정의).
 *
 * <p>목록·폼·접수 판정은 경로(회원·비회원)를 입력으로 받는다. 오늘 시드는 여섯 창구가 모두 두 경로에 열려 있어 답이 같지만, 회원 전용 창구가 생기면 비회원 목록에서
 * 그 행이 빠지고 그 창구의 폼·접수는 없는 카테고리와 같은 응답을 낸다.
 *
 * <p>없는 카테고리의 응답이 <b>요청 목적에 따라 갈린다</b>: 폼 정의 조회는 404, 접수는 400이다. 폼을 받은 뒤 카테고리가 숨겨진 경우 그 접수는 없는 리소스를
 * 부른 것이 아니라 더 이상 유효하지 않은 값을 보낸 것이다.
 */
@Service
@RequiredArgsConstructor
public class InquiryCategoryService {

  private final InquiryCategoryQueryRepository categoryQueryRepository;
  private final InquiryCategoryRepository categoryRepository;

  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public List<InquiryCategoryResult> list(InquiryCategoryListQuery query) {
    return categoryQueryRepository.findVisible(query.lang(), query.visitorPath()).stream()
        .map(
            row ->
                new InquiryCategoryResult(
                    row.slug(), row.label(), row.description(), row.displayOrder()))
        .toList();
  }

  /** 폼 정의 — 비회원 경로면 회신 이메일 필드가 붙고, 그 필수 여부는 카테고리가 정한다. */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public InquiryFormResult formDefinition(InquiryFormQuery query) {
    InquiryCategory category =
        open(query.categorySlug(), query.visitorPath())
            .orElseThrow(InquiryCategoryNotFoundException::new);
    List<FormFieldSpec> fields =
        query.visitorPath()
            ? formTypeOf(category).visitorFields(category.isVisitorEmailRequired())
            : formTypeOf(category).memberFields();
    return new InquiryFormResult(
        category.getSlug(),
        fields.stream()
            .map(
                field ->
                    new InquiryFormResult.Field(
                        field.name(),
                        field.kind(),
                        field.required(),
                        field.maxLength(),
                        field.options()))
            .toList());
  }

  /** 접수 본문을 읽기 전에 웹 경계가 묻는 값 — 받을 수 없는 카테고리면 400이다. */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public InquiryFormTypeResult openFormType(InquiryFormQuery query) {
    InquiryCategory category =
        open(query.categorySlug(), query.visitorPath())
            .orElseThrow(() -> new InvalidRequestException("접수할 수 없는 문의 카테고리입니다."));
    return new InquiryFormTypeResult(
        formTypeOf(category).code(), category.isVisitorEmailRequired());
  }

  /** 그 경로가 고를 수 있는 카테고리인가 — 회원 전용 창구는 비회원에게 없는 창구와 같다. */
  private Optional<InquiryCategory> open(String slug, boolean visitorPath) {
    return categoryRepository
        .findBySlug(slug)
        .filter(visitorPath ? InquiryCategory::isOpenToVisitor : InquiryCategory::isOpen);
  }

  /** 행의 폼 종류가 어휘 밖이면 설정 오류다 — 요청을 탓하지 않고 500 으로 드러낸다. */
  private FormType formTypeOf(InquiryCategory category) {
    return FormType.tryFrom(category.getFormType())
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "폼 종류가 어휘 밖입니다: slug=%s, formType=%s"
                        .formatted(category.getSlug(), category.getFormType())));
  }
}
