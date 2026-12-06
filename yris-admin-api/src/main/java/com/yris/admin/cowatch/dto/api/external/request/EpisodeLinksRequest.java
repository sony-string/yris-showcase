package com.yris.admin.cowatch.dto.api.external.request;

import java.util.List;

/**
 * 우리 회차 연결 저장 본문 — {@code links}가 이 작품 연결 전부다(전체 교체). 떼기는 {@code {"animeId": null, "links": []}}.
 *
 * <p>검증 애노테이션을 붙이지 않는다 — §3.2의 순서(400 → 404 → 400 → 409 → 409)를 service가 그대로 진다.
 */
public record EpisodeLinksRequest(Long animeId, List<Link> links) {

  public record Link(Long cowatchEpisodeId, Long episodeId) {}
}
