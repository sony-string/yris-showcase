package com.yris.admin.reveal.dto.interdomain.query;

/**
 * 공개 회차 묶음 하나의 조회 조건.
 *
 * @param animeId 대상 작품
 * @param groupRef 경로의 묶음 참조 — 해독 전 원문이다
 */
public record NameRevealGroupQuery(long animeId, String groupRef) {}
