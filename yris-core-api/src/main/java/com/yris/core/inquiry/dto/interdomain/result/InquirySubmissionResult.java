package com.yris.core.inquiry.dto.interdomain.result;

/** 접수 결과 — 식별자 하나다. 접수 번호를 따로 두지 않는다(화면도 번호를 보여 주지 않는다). */
public record InquirySubmissionResult(Long inquiryId) {}
