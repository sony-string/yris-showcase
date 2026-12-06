package com.yris.core.guide.dto.interdomain.query;

/**
 * 신고 대상 회차 해석 입력 — 화면이 고른 좌표 그대로다.
 *
 * <p>저장 형태({@code episode_id})가 아니라 튜플로 받는 것은 회차 표현 변환을 가이드 도메인 한 곳에 가둬 두기 위해서다.
 */
public record ReportTargetQuery(Long animeId, Integer seasonNumber, Integer episodeNumber) {}
