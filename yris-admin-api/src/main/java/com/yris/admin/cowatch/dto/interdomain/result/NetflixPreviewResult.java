package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/**
 * 미리 모으기(§3.5) — 끼웠을 때의 개수만 계산하고 쓰지 않는다. 넷플릭스 제목은 응답에만 싣는다.
 *
 * @param netflixTitle 넷플릭스 작품명, 없으면 {@code 넷플릭스 <netflixTitleId>} — null 없음, 저장 안 함
 * @param titleMismatch 넷플릭스 작품명이 없으면 거짓(견줄 이름이 없음)
 * @param emptyEpisodeCount 지금 끼울 수 있는 빈 회차 수
 */
public record NetflixPreviewResult(
    long netflixTitleId,
    String netflixTitle,
    boolean titleMismatch,
    List<Episode> episodes,
    int emptyEpisodeCount,
    int leftoverCount,
    int inUseSkipped) {

  public NetflixPreviewResult {
    episodes = List.copyOf(episodes);
  }

  /** 시즌 순, 화 순. {@code title}은 null 가능. */
  public record Episode(long netflixVideoId, String seasonName, int number, String title) {}
}
