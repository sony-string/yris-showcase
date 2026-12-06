package com.yris.admin.inquiry.dto.api.external.response;

import java.time.Instant;

/**
 * 상세 — 목록 한 줄의 필드에 본문과 처리 기록을 더한 형태다.
 *
 * <p>목록 필드를 중첩으로 감싸지 않고 펴서 싣는다. 화면이 상세를 한 벌로 읽으므로 한 단 깊어질 이유가 없다.
 */
public record InquiryDetailResponse(
    long id,
    String category,
    String categoryLabel,
    String status,
    String displayTitle,
    InquirySubmitterResponse submitter,
    String assigneeAdminId,
    InquiryReportResponse report,
    Instant createdAt,
    Instant closedAt,
    String title,
    String content,
    String requestedAnimeTitle,
    Instant inProgressAt,
    String closingNote,
    Instant updatedAt) {}
