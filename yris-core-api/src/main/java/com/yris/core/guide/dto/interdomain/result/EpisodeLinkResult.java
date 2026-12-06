package com.yris.core.guide.dto.interdomain.result;

/** 인접 회차 — 튜플 + 제목(nullable). */
public record EpisodeLinkResult(int seasonNumber, int episodeNumber, String title) {}
