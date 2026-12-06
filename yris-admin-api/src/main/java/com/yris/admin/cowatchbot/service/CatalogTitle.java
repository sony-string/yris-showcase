package com.yris.admin.cowatchbot.service;

import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.util.List;
import java.util.Optional;

/**
 * 같이보기 작품 하나의 읽기 전용 모습 — 지우지 않은 회차를 (시즌, 화) 순서로 든다(SPEC-FDH-307-admin-be §3.2·§3.7).
 *
 * @param cowatchTitleId 같이보기 작품 id
 * @param titleKo 한국어 이름
 * @param published 공개 여부
 * @param episodes 지우지 않은 회차, (시즌, 화) 오름차순
 */
public record CatalogTitle(
    long cowatchTitleId, String titleKo, boolean published, List<CatalogEpisode> episodes) {

  public CatalogTitle {
    episodes = List.copyOf(episodes);
  }

  public Optional<CatalogEpisode> episode(long cowatchEpisodeId) {
    return episodes.stream().filter(e -> e.cowatchEpisodeId() == cowatchEpisodeId).findFirst();
  }

  /** 범위 안(시작~끝 포함) 회차 중 그 OTT 링크가 있는 수(SPEC-FDH-409-admin §3.6). 범위를 못 잡으면 0. */
  public int playableCount(
      long startCowatchEpisodeId, long endCowatchEpisodeId, Provider provider) {
    int from = indexOf(startCowatchEpisodeId);
    int to = indexOf(endCowatchEpisodeId);
    if (from < 0 || to < 0 || from > to) {
      return 0;
    }
    return (int) episodes.subList(from, to + 1).stream().filter(e -> e.hasLink(provider)).count();
  }

  public int indexOf(long cowatchEpisodeId) {
    for (int i = 0; i < episodes.size(); i++) {
      if (episodes.get(i).cowatchEpisodeId() == cowatchEpisodeId) {
        return i;
      }
    }
    return -1;
  }

  /**
   * 회차 하나.
   *
   * @param netflixVideoId 넷플릭스 회차 id — 링크가 없으면 null(링크 표에서 읽는다)
   * @param runtimeSec 저장 러닝타임(초) — 없으면 null
   * @param tvingVideoId TVING 회차 코드 — 링크가 없으면 null
   * @param coupangPlayVideoId 쿠팡플레이 회차 UUID — 링크가 없으면 null
   */
  public record CatalogEpisode(
      long cowatchEpisodeId,
      int seasonNumber,
      int episodeNumber,
      String titleKo,
      Long netflixVideoId,
      Integer runtimeSec,
      String tvingVideoId,
      String coupangPlayVideoId) {

    /** 넷플릭스·TVING만 아는 모양 — 쿠팡플레이 링크 없음. */
    public CatalogEpisode(
        long cowatchEpisodeId,
        int seasonNumber,
        int episodeNumber,
        String titleKo,
        Long netflixVideoId,
        Integer runtimeSec,
        String tvingVideoId) {
      this(
          cowatchEpisodeId,
          seasonNumber,
          episodeNumber,
          titleKo,
          netflixVideoId,
          runtimeSec,
          tvingVideoId,
          null);
    }

    /** 넷플릭스만 아는 옛 모양 — TVING 링크 없음. */
    public CatalogEpisode(
        long cowatchEpisodeId,
        int seasonNumber,
        int episodeNumber,
        String titleKo,
        Long netflixVideoId,
        Integer runtimeSec) {
      this(
          cowatchEpisodeId,
          seasonNumber,
          episodeNumber,
          titleKo,
          netflixVideoId,
          runtimeSec,
          null,
          null);
    }

    /** 그 OTT 링크(사라짐 아님)가 있나. */
    public boolean hasLink(Provider provider) {
      return switch (provider) {
        case NETFLIX -> netflixVideoId != null;
        case TVING -> tvingVideoId != null;
        case COUPANG_PLAY -> coupangPlayVideoId != null;
      };
    }
  }
}
