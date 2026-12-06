package com.yris.admin.review.dto.interdomain.query;

/**
 * 사실 하나의 사용처 조회 조건 — 검증 전 문자열이다. 셋 다 필수다.
 *
 * @param animeId 대상 작품
 * @param episode 사실의 회차
 * @param block 사실의 블록
 * @param foldKey 사실의 저장 키
 */
public record FactUsageQuery(long animeId, String episode, String block, String foldKey) {}
