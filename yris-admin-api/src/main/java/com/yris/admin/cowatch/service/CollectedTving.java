package com.yris.admin.cowatch.service;

import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Media;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Span;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 어드민 확장이 모은 TVING 작품 하나(SPEC-FDH-409-admin §3.2 {@code collected}, 규약 3과 같은 모양) — 검사를 마친 올리기 본문이다.
 *
 * <p>회차 순서가 곧 끼우는 순서다. 작품명·회차 제목은 대조와 응답에만 쓰고 저장·로그에 남기지 않는다(NFR-3).
 *
 * @param bundleCode 묶음 코드 {@code T\d{9}}, 없으면 null
 * @param seasonNo 대조용, 저장하지 않는다
 * @param title 대조용 TVING 작품명 — 없을 수 있다
 */
record CollectedTving(
    String tvingTitleId,
    String bundleCode,
    Integer seasonNo,
    String title,
    List<Episode> episodes) {

  CollectedTving {
    episodes = List.copyOf(episodes);
  }

  /** 목록 — 올린 순서 그대로의 회차 코드. */
  List<String> videoIds() {
    return episodes.stream().map(Episode::videoId).toList();
  }

  /** 코드 → 길이·구간. */
  Map<String, Media> media() {
    Map<String, Media> media = new LinkedHashMap<>();
    episodes.forEach(episode -> media.put(episode.videoId(), episode.media()));
    return media;
  }

  OttMerge.Collected merged() {
    return OttMerge.Collected.tving(videoIds(), media());
  }

  /**
   * 모은 회차 한 줄.
   *
   * @param number TVING 화수 — 저장하지 않는다
   * @param title 회차 제목 — 저장하지 않는다
   * @param runtimeSec 1 이상 또는 null
   * @param opening 구간, 빈 구간(시작 = 끝)이면 null
   * @param recap 구간, 빈 구간이면 null
   */
  record Episode(
      String videoId, int number, String title, Integer runtimeSec, Span opening, Span recap) {

    Media media() {
      return new Media(runtimeSec, opening, recap);
    }
  }
}
