package com.yris.admin.inquiry.dto.interdomain.result;

import java.time.Instant;

/**
 * 문의 상세 — 목록 한 줄에 본문과 처리 기록을 더한 것이다.
 *
 * <p>목록 필드를 다시 나열하지 않고 중첩으로 두는 것은 두 응답이 어긋나지 않게 하기 위해서다. 평평하게 펴는 것은 웹 경계의 일이다.
 */
public record InquiryDetailResult(
    InquiryItemResult item,
    String title,
    String content,
    String requestedAnimeTitle,
    Instant inProgressAt,
    String closingNote,
    Instant updatedAt) {}
