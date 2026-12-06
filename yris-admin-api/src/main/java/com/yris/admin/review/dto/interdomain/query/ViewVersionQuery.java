package com.yris.admin.review.dto.interdomain.query;

/**
 * 판 단건 조회 조건 — 뷰 키와 판 번호를 검증 전 원문으로 받는다.
 *
 * @param viewKey 대상 뷰의 콜론 4튜플
 * @param version 판 번호 원문
 */
public record ViewVersionQuery(String viewKey, String version) {}
