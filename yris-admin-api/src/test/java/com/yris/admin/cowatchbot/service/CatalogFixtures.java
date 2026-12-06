package com.yris.admin.cowatchbot.service;

import java.util.ArrayList;
import java.util.List;

/**
 * SPEC-FDH-307-admin-be §4 공통 준비의 작품 셋(단위 테스트용 모습).
 *
 * <ul>
 *   <li>T 「진격의 거인」(3, 공개) — 94화, 모두 링크, 1,560초. S1 13화(49~61) · S2 12화(2153~2164) · S3
 *       34화(2165~2198) · S4 35화(2199~2233). S1E7 = 55, S1E8 = 56, S2E1 = 2153, S2E12 = 2164, S4E35
 *       = 2233.
 *   <li>F 「장송의 프리렌」(7, 공개) — S1E1(70) · S1E2(71, 링크 없음) · S1E3(72).
 *   <li>H 「하이큐!!」(9, 비공개) — S1E1(90).
 * </ul>
 */
final class CatalogFixtures {

  static final long T = 3;
  static final long F = 7;
  static final long H = 9;

  static final long T_S1E1 = 49;
  static final long T_S1E7 = 55;
  static final long T_S1E8 = 56;
  static final long T_S2E1 = 2153;
  static final long T_S2E12 = 2164;
  static final long T_S4E35 = 2233;

  static final long F_S1E1 = 70;
  static final long F_S1E2 = 71;
  static final long F_S1E3 = 72;

  static final int[] T_SEASONS = {13, 12, 34, 35};

  private CatalogFixtures() {}

  /** T 의 회차 목록 — (시즌, 화, id). id 는 S1 이 49부터, S2 부터는 2153부터 이어진다. */
  static List<CatalogTitle.CatalogEpisode> attackOnTitanEpisodes() {
    List<CatalogTitle.CatalogEpisode> episodes = new ArrayList<>();
    long id = T_S1E1;
    for (int season = 1; season <= T_SEASONS.length; season++) {
      if (season == 2) {
        id = T_S2E1;
      }
      for (int number = 1; number <= T_SEASONS[season - 1]; number++) {
        episodes.add(
            new CatalogTitle.CatalogEpisode(
                id, season, number, "S%dE%d 화".formatted(season, number), 80_000L + id, 1560));
        id++;
      }
    }
    return episodes;
  }

  static CatalogTitle attackOnTitan() {
    return new CatalogTitle(T, "진격의 거인", true, attackOnTitanEpisodes());
  }

  static CatalogTitle frieren() {
    return new CatalogTitle(
        F,
        "장송의 프리렌",
        true,
        List.of(
            new CatalogTitle.CatalogEpisode(F_S1E1, 1, 1, "모험의 끝", 81_001L, 1440),
            new CatalogTitle.CatalogEpisode(F_S1E2, 1, 2, "마법 같은 거", null, 1440),
            new CatalogTitle.CatalogEpisode(F_S1E3, 1, 3, "사람을 죽이는 마법", 81_003L, 1440)));
  }

  static CatalogTitle haikyu() {
    return new CatalogTitle(
        H,
        "하이큐!!",
        false,
        List.of(new CatalogTitle.CatalogEpisode(90, 1, 1, "끝과 시작", 82_001L, 1440)));
  }
}
