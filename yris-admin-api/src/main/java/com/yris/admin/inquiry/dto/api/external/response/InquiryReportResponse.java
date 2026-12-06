package com.yris.admin.inquiry.dto.api.external.response;

/** 신고 맥락 — 가이드 오류 신고가 아니면 이 객체 자체가 {@code null}이다. */
public record InquiryReportResponse(
    Long animeId,
    Integer seasonNumber,
    Integer episodeNumber,
    String animeTitle,
    String blockType,
    String reportType,
    String lang) {}
