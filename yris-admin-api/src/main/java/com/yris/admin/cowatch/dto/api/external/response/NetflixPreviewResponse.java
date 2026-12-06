package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/**
 * 미리 모으기(§3.5) — 넷플릭스 제목은 저장하지 않는다.
 *
 * @param netflixTitle 넷플릭스 작품명, 없으면 {@code 넷플릭스 <netflixTitleId>} — null 없음
 * @param titleMismatch 넷플릭스 작품명이 없으면 거짓
 */
public record NetflixPreviewResponse(
    long netflixTitleId,
    String netflixTitle,
    boolean titleMismatch,
    List<Episode> episodes,
    int emptyEpisodeCount,
    int leftoverCount,
    int inUseSkipped) {

  /** 시즌 순, 화 순. {@code title}은 null 가능. */
  public record Episode(long netflixVideoId, String seasonName, int number, String title) {}
}
