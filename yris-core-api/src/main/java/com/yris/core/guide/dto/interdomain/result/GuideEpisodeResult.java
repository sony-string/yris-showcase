package com.yris.core.guide.dto.interdomain.result;

/** 요청 경계 회차 — {@code title}·{@code prev}·{@code next}는 nullable. */
public record GuideEpisodeResult(
    int seasonNumber,
    int episodeNumber,
    String title,
    EpisodeLinkResult prev,
    EpisodeLinkResult next) {}
