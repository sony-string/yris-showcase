package com.yris.cowatch.catalog.dto.interdomain.query;

/**
 * 공개 작품 목록·검색 조회.
 *
 * @param query 검색어 — 앞뒤 공백을 뺀 값, 없거나 공백뿐이면 null. 정규화·매칭은 DB 함수 몫이다
 * @param page 1부터 세는 쪽 번호
 */
public record CowatchTitleSearchQuery(String query, int page) {}
