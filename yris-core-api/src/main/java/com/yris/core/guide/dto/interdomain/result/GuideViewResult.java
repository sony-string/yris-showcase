package com.yris.core.guide.dto.interdomain.result;

import java.util.List;

/** 가이드 조회 결과 — 컨트롤러가 웹 경계 DTO로 변환한다(변환 방향 규약 — backend-module.md 룰 1). */
public record GuideViewResult(
    GuideAnimeResult anime,
    GuideEpisodeResult episode,
    EpisodePointResult publishedCeiling,
    List<GuideBlockResult> blocks) {}
