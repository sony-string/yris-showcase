package com.yris.admin.audit.service;

import com.yris.admin.audit.dto.interdomain.query.AuditLogPageQuery;
import com.yris.admin.audit.dto.interdomain.result.AuditLogPageResult;
import com.yris.admin.audit.entity.AdminAuditLog;
import com.yris.admin.audit.repository.AdminAuditLogRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 감사 로그 읽기 — 도메인의 이력 화면이 {@code dto.interdomain} 질의로 부른다(같이보기 이력 FDH-230이 첫 소비자, LD-5).
 *
 * <p>대상 종류로 먼저 거른다 — 다른 도메인(큐레이션 등)의 줄이 섞이지 않는다. 조회 인덱스는 {@code admin_audit_log_target_idx}다.
 */
@Service
@Transactional(transactionManager = "transactionManager", readOnly = true)
public class AuditLogQueryService {

  private static final Sort NEWEST_FIRST =
      Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

  private final AdminAuditLogRepository adminAuditLogRepository;

  public AuditLogQueryService(AdminAuditLogRepository adminAuditLogRepository) {
    this.adminAuditLogRepository = adminAuditLogRepository;
  }

  public AuditLogPageResult page(AuditLogPageQuery query) {
    Page<AdminAuditLog> page =
        adminAuditLogRepository.findPage(
            query.targetType(),
            query.targetId(),
            query.action(),
            PageRequest.of(query.page() - 1, query.size(), NEWEST_FIRST));
    return new AuditLogPageResult(
        page.getContent().stream()
            .map(
                log ->
                    new AuditLogPageResult.Entry(
                        log.getId(),
                        log.getCreatedAt(),
                        log.getActorName(),
                        log.getAction(),
                        log.getTargetId(),
                        log.getTargetLabel(),
                        log.getDetail()))
            .toList(),
        page.getTotalElements());
  }
}
