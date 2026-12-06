package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleCatalog;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleEpisode;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleTitle;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** TVING 편성 규칙(SPEC-FDH-409-admin §3.6, SD-16) — 링크는 고른 OTT로, 길이는 TVING 링크 길이 먼저. */
class ScheduleSlotRulesTvingTest {

  @Test
  @DisplayName("A47 — TVING 링크 runtime_sec null이면 회차 runtime_sec → TMDB 분×60 순")
  void runtimeFallback() {
    assertThat(ScheduleSlotRules.runtimeSec(tving(1446, 1560, 24), Provider.TVING)).isEqualTo(1446);
    assertThat(ScheduleSlotRules.runtimeSec(tving(null, 1560, 24), Provider.TVING)).isEqualTo(1560);
    assertThat(ScheduleSlotRules.runtimeSec(tving(null, null, 24), Provider.TVING)).isEqualTo(1440);
    assertThat(ScheduleSlotRules.runtimeSec(tving(1446, 1560, 24), Provider.NETFLIX))
        .as("넷플릭스는 링크 길이를 보지 않는다")
        .isEqualTo(1560);
  }

  @Test
  @DisplayName("A46(규칙) — TVING 범위에 TVING 링크 없는 회차면 episode has no tving link, 넷플릭스 링크만 있어도 같다")
  void requiresTvingLink() {
    ScheduleEpisode netflixOnly = new ScheduleEpisode(2, 17, 1, 2, 81_234_568L, 1560, 24);
    ScheduleCatalog catalog =
        new ScheduleCatalog(
            new ScheduleTitle(17, "주술회전", true, null), List.of(tving(1446, 1560, 24), netflixOnly));

    assertThatThrownBy(() -> ScheduleSlotRules.range(Optional.of(catalog), 1, 2, Provider.TVING))
        .isInstanceOf(CowatchScheduleException.class)
        .hasMessage("episode has no tving link");
    assertThat(ScheduleSlotRules.range(Optional.of(catalog), 1, 1, Provider.TVING).totalSec())
        .isEqualTo(1446);
  }

  @Test
  @DisplayName(
      "cowatch-extension#66 — 쿠팡플레이도 링크 길이 먼저, 쿠팡 링크 없는 회차면 episode has no coupang_play link")
  void coupangPlayRuntimeAndLink() {
    assertThat(ScheduleSlotRules.runtimeSec(coupangPlay(1440, 1560, 24), Provider.COUPANG_PLAY))
        .isEqualTo(1440);
    assertThat(ScheduleSlotRules.runtimeSec(coupangPlay(null, 1560, 24), Provider.COUPANG_PLAY))
        .isEqualTo(1560);
    assertThat(ScheduleSlotRules.runtimeSec(coupangPlay(1440, 1560, 24), Provider.TVING))
        .as("다른 OTT 링크 길이는 보지 않는다")
        .isEqualTo(1560);

    ScheduleCatalog catalog =
        new ScheduleCatalog(
            new ScheduleTitle(17, "주술회전", true, null),
            List.of(coupangPlay(1440, 1560, 24), tving(1446, 1560, 24)));
    assertThat(
            ScheduleSlotRules.range(Optional.of(catalog), 1, 1, Provider.COUPANG_PLAY).totalSec())
        .isEqualTo(1440);
    ScheduleCatalog tvingOnly =
        new ScheduleCatalog(
            new ScheduleTitle(17, "주술회전", true, null), List.of(tving(1446, 1560, 24)));
    assertThatThrownBy(
            () -> ScheduleSlotRules.range(Optional.of(tvingOnly), 1, 1, Provider.COUPANG_PLAY))
        .isInstanceOf(CowatchScheduleException.class)
        .hasMessage("episode has no coupang_play link");
  }

  private static ScheduleEpisode coupangPlay(Integer linkSec, Integer runtimeSec, Integer tmdbMin) {
    return new ScheduleEpisode(
        1,
        17,
        1,
        1,
        null,
        runtimeSec,
        tmdbMin,
        null,
        null,
        "21d1ec6a-7c50-402e-acda-8bf722bf65af",
        linkSec);
  }

  private static ScheduleEpisode tving(Integer linkSec, Integer runtimeSec, Integer tmdbMin) {
    return new ScheduleEpisode(1, 17, 1, 1, null, runtimeSec, tmdbMin, "E003278306", linkSec);
  }
}
