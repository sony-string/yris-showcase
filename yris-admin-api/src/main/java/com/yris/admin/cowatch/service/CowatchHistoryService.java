package com.yris.admin.cowatch.service;

import com.yris.admin.audit.dto.interdomain.query.AuditLogPageQuery;
import com.yris.admin.audit.dto.interdomain.result.AuditLogPageResult;
import com.yris.admin.audit.service.AuditLogQueryService;
import com.yris.admin.cowatch.dto.interdomain.query.CowatchHistoryQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchHistoryPageResult;
import com.yris.admin.cowatch.exception.CowatchException;
import org.springframework.stereotype.Service;

/**
 * 같이보기 변경 이력 — 감사 로그에서 {@code target_type = cowatch_title}인 줄만 기록 시각 내림차순(같으면 ID 내림차순)으로(LD-5).
 *
 * <p>감사 도메인의 조회 서비스를 {@code dto.interdomain} 질의로 부른다(ArchUnit 룰 5). 작품 추가 첫 저장 실패 줄은 {@code
 * target_id}가 없어 작품 거르기에 잡히지 않고 전체 이력에만 보인다(§3.7).
 */
@Service
public class CowatchHistoryService {

  private final AuditLogQueryService auditLogQueryService;

  public CowatchHistoryService(AuditLogQueryService auditLogQueryService) {
    this.auditLogQueryService = auditLogQueryService;
  }

  public CowatchHistoryPageResult page(CowatchHistoryQuery query) {
    Long titleId =
        CowatchRequestValidator.blankToNull(query.titleId()) == null
            ? null
            : CowatchRequestValidator.positiveLongQuery(query.titleId(), "titleId");
    String action = CowatchRequestValidator.blankToNull(query.action());
    if (action != null && !CowatchAuditActions.ALL.contains(action)) {
      throw CowatchException.invalidQuery("action must be one of " + CowatchAuditActions.ALL);
    }
    int page = CowatchRequestValidator.page(query.page());
    int size = CowatchRequestValidator.size(query.size());

    AuditLogPageResult result =
        auditLogQueryService.page(
            new AuditLogPageQuery(CowatchAuditActions.TARGET_TYPE, titleId, action, page, size));
    return new CowatchHistoryPageResult(
        result.entries().stream()
            .map(
                entry ->
                    new CowatchHistoryPageResult.Item(
                        entry.id(),
                        entry.createdAt(),
                        entry.actorName(),
                        entry.action(),
                        entry.targetId(),
                        entry.targetLabel(),
                        entry.detailJson()))
            .toList(),
        page,
        size,
        result.totalCount());
  }
}
