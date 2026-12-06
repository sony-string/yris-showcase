package com.yris.admin.anime.dto.api.external.request;

/**
 * 작품 제목 저장 요청. 비거나 공백뿐인 언어는 손대지 않는다 — 제목을 지우는 경로는 없다.
 *
 * <p>검증 애노테이션을 달지 않는다 — 계약이 정한 슬러그({@code missing-required-field}·{@code invalid-request})는
 * service가 낸다.
 */
public record SaveAnimeTitlesRequest(String titleKo, String titleEn) {}
