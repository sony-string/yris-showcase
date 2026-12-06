package com.yris.core.guide.dto.interdomain.result;

import java.util.List;

/** 시즌 하나의 회차 목록 — opened 회차가 0인 시즌은 결과에 나타나지 않는다(ED-d). */
public record SeasonEpisodesResult(int seasonNumber, List<EpisodeItemResult> episodes) {}
