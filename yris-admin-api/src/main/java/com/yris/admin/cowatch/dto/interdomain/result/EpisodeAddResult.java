package com.yris.admin.cowatch.dto.interdomain.result;

/**
 * 회차 직접 추가의 응답 — 작품 조회와 새 회차 ID(ARCH §5.1).
 *
 * @param cowatchEpisodeId 새로 넣은 회차
 */
public record EpisodeAddResult(CowatchTitleResult result, long cowatchEpisodeId) {

  public EpisodeAddResult withResult(CowatchTitleResult replaced) {
    return new EpisodeAddResult(replaced, cowatchEpisodeId);
  }
}
