package com.yris.core.guide.dto.interdomain.result;

/** 작품 헤더 메타 — {@code coverAssetUrl}은 서버가 CDN base를 붙인 절대 URL이다(backend/api.md 에셋 규칙). */
public record GuideAnimeResult(
    long animeId, String title, String coverAssetUrl, Integer totalEpisodes, String genreCode) {}
