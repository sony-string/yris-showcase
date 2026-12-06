package com.yris.admin.cowatch.dto.interdomain.query;

/**
 * 저장 전 회차 표 — 둘 다 검증 전 원문.
 *
 * @param kind {@code TV}·{@code MOVIE}. 없거나 빈 값이면 {@code TV}(SD-32)
 */
public record TmdbPreviewQuery(String tmdbId, String kind) {}
