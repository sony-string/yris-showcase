package com.yris.admin.cowatch.dto.interdomain.query;

/** 연결안 — {@code animeId}는 검증 전 원문. */
public record EpisodeLinkSuggestionQuery(long cowatchTitleId, String animeId) {}
