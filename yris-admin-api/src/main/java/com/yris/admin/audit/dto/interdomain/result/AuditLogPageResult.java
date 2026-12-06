package com.yris.admin.audit.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 감사 로그 한 페이지 — 기록 시각 내림차순(같으면 ID 내림차순).
 *
 * @param totalCount 거른 뒤 전체 건수
 */
public record AuditLogPageResult(List<Entry> entries, long totalCount) {

  public AuditLogPageResult {
    entries = List.copyOf(entries);
  }

  /**
   * @param detailJson JSON 객체 원문 — 없으면 null
   */
  public record Entry(
      long id,
      Instant createdAt,
      String actorName,
      String action,
      Long targetId,
      String targetLabel,
      String detailJson) {}
}
