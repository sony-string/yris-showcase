package com.yris.core.inquiry.dto.interdomain.query;

/**
 * 폼 정의 조회 입력.
 *
 * @param visitorPath 비회원 경로 여부 — 회신 이메일 필드가 붙는지를 가른다. 창구가 열려 있는지는 두 경로가 같은 기준으로 본다
 */
public record InquiryFormQuery(String categorySlug, String lang, boolean visitorPath) {}
