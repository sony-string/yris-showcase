package com.yris.admin.cowatch.dto.interdomain.command;

import java.util.List;

/**
 * 우리 회차 연결 저장 — 보낸 {@code links}가 이 작품 연결 전부다(전체 교체).
 *
 * @param links 본문에 키가 없으면 null — 원소 칸도 null일 수 있다(검증은 service)
 */
public record SaveEpisodeLinksCommand(
    long cowatchTitleId, Long animeId, List<Link> links, String actorName) {

  public record Link(Long cowatchEpisodeId, Long episodeId) {}
}
