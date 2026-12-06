package com.yris.admin.activity.dto.interdomain.query;

/**
 * 공개 회차 변경 기록 조회 요청 — 쿼리 파라미터 원문 그대로. 해석·검증은 service 몫이다.
 *
 * @param animeId 대상 작품
 * @param page 쪽 번호 원문. {@code null}이면 첫 쪽
 */
public record RevealActivityQuery(long animeId, String page) {}
