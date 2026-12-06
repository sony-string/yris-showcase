package com.yris.core.guide.dto.api.external.response;

import java.util.List;

/**
 * 가이드 조회 응답 — ARCH-FDH-7 §5.1 스키마의 와이어 형태.
 *
 * <p>{@code blocks}가 빈 배열이면 "준비 중"이다(SD-4) — 404가 아니고, FE가 안내 화면을 낸다. 판정 근거는 {@code
 * publishedCeiling}이 아니라 이 배열 자체다.
 */
public record GuideResponse(
    GuideAnimeResponse anime,
    GuideEpisodeResponse episode,
    EpisodePointResponse publishedCeiling,
    List<GuideBlockResponse> blocks) {}
