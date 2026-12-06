package com.yris.admin.curation.dto.interdomain.query;

/**
 * 페이지 모수 조회의 거르기 축.
 *
 * @param status 게시 여부 — 검증 전 원문이다({@code published}·{@code archived}·생략)
 * @param query 제목(ko)·슬러그 부분일치 검색어 — 검증 전 원문이다
 */
public record CurationPageQuery(String status, String query) {}
