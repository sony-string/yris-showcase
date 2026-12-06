package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/** Wikidata 짝(§3.5). {@code wikidataStatus}는 {@code OK}·{@code FAILED}. */
public record NetflixCandidatesResponse(List<Long> netflixTitleIds, String wikidataStatus) {}
