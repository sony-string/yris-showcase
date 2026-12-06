package com.yris.core.guide.dto.interdomain.query;

import java.util.UUID;

/**
 * 가이드 조회 도메인 계약 — 검증을 통과한 값만 담는다 (SPEC-FDH-7-serving §3.1).
 *
 * @param userId 인증된 사용자 id — 익명이면 null(익명 강등 · FR-2). 최근 조회 부수효과의 유일한 분기 입력이며 응답 내용에는 영향이 없다(게이팅
 *     무판정 — LD-7)
 * @param visitorId 비회원 조회를 집계에 남길 방문자 번호(SPEC-FDH-401 §3) — 쿠키·헤더로 돌아온 번호만 오고, 이번 요청에서 새로 만든
 *     번호·집계하지 않는 호출(첫 HTML)은 {@code null}이다. 회원이면 보지 않는다. 응답 내용에는 영향이 없다
 */
public record GuideViewQuery(
    long animeId, int season, int episode, String lang, Long userId, UUID visitorId) {}
