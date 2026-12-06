package com.yris.admin.inquiry.dto.api.external.response;

import java.time.Instant;

/**
 * 목록 한 줄.
 *
 * <p>본문을 싣지 않는다 — 목록이 한 줄로 보여 주는 것은 표시 제목이고, 본문·처리 기록은 상세의 몫이다.
 */
public record InquiryRowResponse(
    long id,
    String category,
    String categoryLabel,
    String status,
    String displayTitle,
    InquirySubmitterResponse submitter,
    String assigneeAdminId,
    InquiryReportResponse report,
    Instant createdAt,
    Instant closedAt) {}
