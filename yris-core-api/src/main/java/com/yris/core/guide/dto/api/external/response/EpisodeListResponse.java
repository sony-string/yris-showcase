package com.yris.core.guide.dto.api.external.response;

import java.util.List;

/**
 * 회차 목록 응답 (SPEC-FDH-26-episode-dialog ED-d) — 회차 0이면 {@code seasons: []}.
 *
 * <p>{@code publishedCeiling}은 가이드 응답과 같은 튜플 모양이고 null이면 키째 {@code null}로 나간다(ARCH-FDH-112 §5 — 게시
 * 이력 없음 또는 조회 실패). 회차 추론 패널의 「준비 중」 판정이 이 값을 쓴다(LD-9).
 */
public record EpisodeListResponse(
    List<EpisodeSeasonResponse> seasons, EpisodePointResponse publishedCeiling) {}
