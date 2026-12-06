package com.yris.core.guide.dto.api.external.response;

import java.util.List;

/** 시즌 하나 — 회차 오름차순. */
public record EpisodeSeasonResponse(int seasonNumber, List<EpisodeListItemResponse> episodes) {}
