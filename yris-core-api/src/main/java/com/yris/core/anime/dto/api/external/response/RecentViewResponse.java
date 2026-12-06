package com.yris.core.anime.dto.api.external.response;

/** 카드에 동봉되는 최근 조회 회차 — 표기는 가이드 API 와이어와 정합한다(SPEC-FDH-27-entry §3). */
public record RecentViewResponse(int seasonNumber, int episodeNumber) {}
