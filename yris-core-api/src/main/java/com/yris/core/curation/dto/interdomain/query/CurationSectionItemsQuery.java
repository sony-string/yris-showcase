package com.yris.core.curation.dto.interdomain.query;

/**
 * 섹션별 카드 조회 입력.
 *
 * @param slug 섹션의 안정 URL 식별자 — 조회 키의 유일 원천이다.
 * @param lang 요청 언어({@code en|ko}) — 웹 경계에서 검증을 마친 값
 */
public record CurationSectionItemsQuery(String slug, String lang) {}
