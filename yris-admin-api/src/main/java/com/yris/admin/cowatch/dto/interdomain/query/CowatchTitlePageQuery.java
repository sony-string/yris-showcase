package com.yris.admin.cowatch.dto.interdomain.query;

/** 목록 쿼리 — 검증 전 원문. 빈 문자열은 생략과 같다(§3.4). */
public record CowatchTitlePageQuery(
    String query, String status, String autoRefresh, String page, String size) {}
