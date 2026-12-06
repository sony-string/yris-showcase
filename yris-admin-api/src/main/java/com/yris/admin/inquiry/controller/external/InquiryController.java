package com.yris.admin.inquiry.controller.external;

import com.yris.admin.common.dto.PageResponse;
import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.inquiry.dto.api.external.request.InquiryStatusChangeRequest;
import com.yris.admin.inquiry.dto.api.external.response.InquiryDetailResponse;
import com.yris.admin.inquiry.dto.api.external.response.InquiryReportResponse;
import com.yris.admin.inquiry.dto.api.external.response.InquiryRowResponse;
import com.yris.admin.inquiry.dto.api.external.response.InquirySubmitterResponse;
import com.yris.admin.inquiry.dto.interdomain.command.ChangeInquiryStatusCommand;
import com.yris.admin.inquiry.dto.interdomain.query.InquiryDetailQuery;
import com.yris.admin.inquiry.dto.interdomain.query.InquiryPageQuery;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryDetailResult;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryItemResult;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryPageResult;
import com.yris.admin.inquiry.service.InquiryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 문의 처리 화면의 HTTP 경계 — 목록·상세·상태 전환.
 *
 * <p><strong>쿼리 파라미터를 문자열로 받는다.</strong> 정수·UUID 로 선언하면 「형식이 틀리다」를 프레임워크가 먼저 4xx 로 처리하고, 그 응답이 카탈로그
 * 슬러그({@code invalid-query})를 잃는다 — 검증은 service 몫이다(형제 목록들과 같은 방식).
 *
 * <p>수행자는 본문이 아니라 세션에서 온다. 본문으로 받으면 누구든 남의 이름으로 담당자가 될 수 있다.
 */
@RestController
@RequestMapping("/v1/inquiries")
public class InquiryController {

  private final InquiryService inquiryService;

  public InquiryController(InquiryService inquiryService) {
    this.inquiryService = inquiryService;
  }

  /** 목록 한 페이지 — 범위 밖 페이지도 200이다. 화면은 함께 오는 전체 건수로 페이지 번호를 다시 그린다. */
  @GetMapping
  public PageResponse<InquiryRowResponse> list(
      @RequestParam(name = "category", required = false) String category,
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "submitterUid", required = false) String submitterUid,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    InquiryPageResult result =
        inquiryService.page(new InquiryPageQuery(category, status, submitterUid, page, size));
    return new PageResponse<>(
        result.items().stream().map(InquiryController::toRow).toList(),
        result.page(),
        result.size(),
        result.totalCount());
  }

  @GetMapping("/{inquiryId}")
  public InquiryDetailResponse detail(@PathVariable long inquiryId) {
    return toResponse(inquiryService.detail(new InquiryDetailQuery(inquiryId)));
  }

  /** 상태 전환 — 응답은 전환 뒤의 상세다. 화면이 그것으로 처리 패널을 바로 갱신한다. */
  @PostMapping("/{inquiryId}/status")
  public InquiryDetailResponse changeStatus(
      @PathVariable long inquiryId,
      @RequestBody InquiryStatusChangeRequest request,
      @AuthenticatedAdmin String actorName) {
    return toResponse(
        inquiryService.changeStatus(
            new ChangeInquiryStatusCommand(
                inquiryId, request.status(), request.note(), actorName)));
  }

  private static InquiryRowResponse toRow(InquiryItemResult item) {
    return new InquiryRowResponse(
        item.id(),
        item.category(),
        item.categoryLabel(),
        item.status(),
        item.displayTitle(),
        toResponse(item.submitter()),
        item.assigneeAdminId(),
        toResponse(item.report()),
        item.createdAt(),
        item.closedAt());
  }

  private static InquiryDetailResponse toResponse(InquiryDetailResult detail) {
    InquiryItemResult item = detail.item();
    return new InquiryDetailResponse(
        item.id(),
        item.category(),
        item.categoryLabel(),
        item.status(),
        item.displayTitle(),
        toResponse(item.submitter()),
        item.assigneeAdminId(),
        toResponse(item.report()),
        item.createdAt(),
        item.closedAt(),
        detail.title(),
        detail.content(),
        detail.requestedAnimeTitle(),
        detail.inProgressAt(),
        detail.closingNote(),
        detail.updatedAt());
  }

  private static InquirySubmitterResponse toResponse(InquiryItemResult.Submitter submitter) {
    return new InquirySubmitterResponse(
        submitter.type(),
        submitter.uid(),
        submitter.name(),
        submitter.email(),
        submitter.emailVerified(),
        submitter.emailStatus());
  }

  /** 신고가 아니면 객체 자체가 없다 — 빈 객체로 내리면 화면이 「신고인데 값이 비었다」로 읽는다. */
  private static InquiryReportResponse toResponse(InquiryItemResult.Report report) {
    if (report == null) {
      return null;
    }
    return new InquiryReportResponse(
        report.animeId(),
        report.seasonNumber(),
        report.episodeNumber(),
        report.animeTitle(),
        report.blockType(),
        report.reportType(),
        report.lang());
  }
}
