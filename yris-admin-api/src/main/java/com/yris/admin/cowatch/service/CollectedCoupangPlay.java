package com.yris.admin.cowatch.service;

import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Media;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 어드민 확장이 모은 쿠팡플레이 작품 하나(어드민 확장 규약 4 {@code coupangPlayCollectedTitle}, cowatch-extension#66) — 검사를
 * 마친 올리기 본문이다.
 *
 * <p>회차 순서가 곧 끼우는 순서다 — 확장이 (시즌, 화) 오름차순으로 보낸다. 작품명·회차 제목·시즌·화는 대조와 응답에만 쓰고 저장·로그에 남기지 않는다(NFR-3).
 * 판·묶음·구간이 없다(더빙판은 따로인 작품이고, 쿠팡 목록에 구간이 없다).
 *
 * @param coupangPlayTitleId 작품 UUID(소문자)
 * @param title 대조용 쿠팡플레이 작품명 — 없을 수 있다
 */
record CollectedCoupangPlay(String coupangPlayTitleId, String title, List<Episode> episodes) {

  CollectedCoupangPlay {
    episodes = List.copyOf(episodes);
  }

  /** 목록 — 올린 순서 그대로의 회차 UUID. */
  List<String> videoIds() {
    return episodes.stream().map(Episode::videoId).toList();
  }

  /** 회차 UUID → 길이(구간 없음). */
  Map<String, Media> media() {
    Map<String, Media> media = new LinkedHashMap<>();
    episodes.forEach(episode -> media.put(episode.videoId(), episode.media()));
    return media;
  }

  OttMerge.Collected merged() {
    return OttMerge.Collected.coupangPlay(videoIds(), media());
  }

  /**
   * 모은 회차 한 줄.
   *
   * @param videoId 회차 UUID(소문자)
   * @param season 쿠팡플레이 시즌 — 저장하지 않는다
   * @param number 시즌 안 화수 — 저장하지 않는다
   * @param title 회차 제목 — 저장하지 않는다
   * @param runtimeSec 1 이상 또는 null
   */
  record Episode(String videoId, int season, int number, String title, Integer runtimeSec) {

    Media media() {
      return new Media(runtimeSec, null, null);
    }
  }
}
