package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.EpisodeLink;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 단위 테스트의 작품 — SPEC §4 고정 데이터. A1 = 17(4127~4138 = 시즌 2 1~12화, 전부 링크 있음, 러닝타임 1,560초), A2 =
 * 23(2301~2303 = 시즌 1 1~3화, 2302 링크 없음, 2303 러닝타임 없음, 1·2화 러닝타임 1,440초). 링크 있는 회차의 영상 ID는 {@code
 * "8100"} + 회차 ID.
 */
final class SyncTitles {

  private SyncTitles() {}

  static SupportedTitle a1() {
    return a1(Set.of());
  }

  /** A1에서 몇 회차를 링크 없음으로 바꾼 변형(A1′ = 4138). */
  static SupportedTitle a1(Set<Long> missing) {
    List<Episode> episodes = new ArrayList<>();
    for (int number = 1; number <= 12; number++) {
      long id = 4126 + number;
      episodes.add(episode(id, number, !missing.contains(id), 1560));
    }
    return new SupportedTitle(
        17, 9L, new AnimeTitle("진격의 거인", null), null, null, List.of(new Season(2, episodes)));
  }

  /**
   * A1에 TVING 링크(1,446초, 영상 {@code E} + 3,278,305 + 화 9자리)를 더하고 몇 회차의 TVING 링크만 뺀 변형(FDH-409 A1-T5
   * = 4131). 넷플릭스 링크는 모두 그대로다.
   */
  static SupportedTitle a1Tving(Set<Long> tvingMissing) {
    List<Episode> episodes = new ArrayList<>();
    for (int number = 1; number <= 12; number++) {
      long id = 4126 + number;
      EpisodeLink netflix = EpisodeLink.of(OttProvider.NETFLIX, "8100" + id, 1560);
      List<EpisodeLink> links =
          tvingMissing.contains(id)
              ? List.of(netflix)
              : List.of(
                  netflix,
                  EpisodeLink.of(OttProvider.TVING, "E%09d".formatted(3_278_305 + number), 1446));
      episodes.add(
          new Episode(
              id,
              null,
              number,
              "8100" + id,
              "https://www.netflix.com/watch/8100" + id,
              "OK",
              1560,
              links));
    }
    return new SupportedTitle(
        17, 9L, new AnimeTitle("진격의 거인", null), null, null, List.of(new Season(2, episodes)));
  }

  static SupportedTitle a2() {
    return new SupportedTitle(
        23,
        null,
        new AnimeTitle("예시 작품", null),
        null,
        null,
        List.of(
            new Season(
                1,
                List.of(
                    episode(2301, 1, true, 1440),
                    episode(2302, 2, false, 1440),
                    episode(2303, 3, true, null)))));
  }

  static Episode episode(long id, int number, boolean linked, Integer runtimeSec) {
    String videoId = linked ? "8100" + id : null;
    return new Episode(
        id,
        null,
        number,
        videoId,
        linked ? "https://www.netflix.com/watch/" + videoId : null,
        linked ? "OK" : "MISSING",
        runtimeSec);
  }
}
