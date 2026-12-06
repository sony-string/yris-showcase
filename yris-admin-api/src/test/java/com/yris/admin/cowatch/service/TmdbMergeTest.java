package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.cowatch.service.TmdbTvClient.Show;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.NumberSource;
import com.yris.admin.testsupport.MutableClock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * §5.2 병합의 규칙 — 방영 판정(한국 날짜), 작품명 번역 없음, 빠진 행의 번호, TMDB 원래 번호 대조·자동 번호·겹침(SPEC §4 케이스
 * 19·20·29·36·188~193).
 *
 * <p>날짜 경계는 가짜 시계와 {@code LocalDate.ofInstant}로 센다 — {@code MutableClock.withZone()}은 UTC 자신을 돌려주므로
 * 서버 존과 무관하게 한국 날짜를 셀 수 있어야 한다.
 */
class TmdbMergeTest {

  private static final Instant NOW = Instant.parse("2026-09-29T03:00:00Z");

  @Test
  @DisplayName("케이스 19 — 전생 귀족 237150, 한국 날짜 2026-09-26: 24화, upcomingSkipped 1")
  void skipsUpcomingEpisode() {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int n = 1; n <= 24; n++) {
      episodes.add(episode(1, n, LocalDate.of(2026, 4, 1).plusWeeks(n - 1)));
    }
    episodes.add(episode(1, 25, LocalDate.of(2026, 9, 27)));
    Show show = new Show(237_150L, "전생 귀족", "Tensei Kizoku", "転生貴族", "ja", episodes, 0);

    TmdbMerge.Preview preview = TmdbMerge.preview(show, LocalDate.of(2026, 9, 26));

    assertThat(preview.rows()).hasSize(24);
    assertThat(preview.upcomingSkipped()).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 20 — 방영일 = 한국 오늘(UTC로는 전날 15시 이후)은 넣고, 내일·없음은 뺀다")
  void usesKoreanDate() {
    MutableClock clock = new MutableClock(Instant.parse("2026-09-28T15:00:00Z"));
    LocalDate today = TmdbMerge.koreanToday(clock);

    assertThat(today).isEqualTo(LocalDate.of(2026, 9, 29));
    assertThat(TmdbMerge.aired(LocalDate.of(2026, 9, 29), today)).isTrue();
    assertThat(TmdbMerge.aired(LocalDate.of(2026, 9, 30), today)).isFalse();
    assertThat(TmdbMerge.aired(null, today)).isFalse();

    clock.setInstant(Instant.parse("2026-09-28T14:59:59Z"));
    assertThat(TmdbMerge.aired(LocalDate.of(2026, 9, 29), TmdbMerge.koreanToday(clock)))
        .as("한국 날짜로 아직 9월 28일")
        .isFalse();
  }

  @Test
  @DisplayName("케이스 29 — ko 이름 = 원어 이름이고 원어가 ja면 titleKo null, en도 같은 규칙, 공백뿐인 이름도 null")
  void dropsUntranslatedNames() {
    assertThat(TmdbMerge.localizedTitle("葬送のフリーレン", "葬送のフリーレン", "ja", "ko")).isNull();
    assertThat(TmdbMerge.localizedTitle("葬送のフリーレン", "葬送のフリーレン", "ja", "en")).isNull();
    assertThat(TmdbMerge.localizedTitle("장송의 프리렌", "葬送のフリーレン", "ja", "ko")).isEqualTo("장송의 프리렌");
    assertThat(TmdbMerge.localizedTitle("Frieren", "Frieren", "en", "en"))
        .as("원어가 그 언어면 그대로")
        .isEqualTo("Frieren");
    assertThat(TmdbMerge.localizedTitle("   ", "x", "ja", "ko")).isNull();
  }

  @Test
  @DisplayName("케이스 29b — 원어 이름의 글자가 모두 라틴 문자면 en 이름이 원어 이름과 같아도 둔다, ko는 그대로 null(SD-39)")
  void keepsLatinOriginalNameAsEnglish() {
    assertThat(TmdbMerge.localizedTitle("SAKAMOTO DAYS", "SAKAMOTO DAYS", "ja", "en"))
        .as("207332")
        .isEqualTo("SAKAMOTO DAYS");
    assertThat(
            TmdbMerge.localizedTitle(
                "Cyberpunk: Edgerunners", "Cyberpunk: Edgerunners", "ja", "en"))
        .as("105248 — 기호·공백은 글자로 세지 않는다")
        .isEqualTo("Cyberpunk: Edgerunners");
    assertThat(TmdbMerge.localizedTitle("SPY×FAMILY", "SPY×FAMILY", "ja", "en"))
        .isEqualTo("SPY×FAMILY");
    assertThat(TmdbMerge.localizedTitle("葬送のフリーレン", "葬送のフリーレン", "ja", "en"))
        .as("라틴 문자가 아닌 원어 이름은 지금처럼 null")
        .isNull();
    assertThat(TmdbMerge.localizedTitle("Les Misérables", "Les Misérables", "fr", "en"))
        .as("악센트 붙은 라틴 문자도 라틴 문자다")
        .isEqualTo("Les Misérables");
    assertThat(TmdbMerge.localizedTitle("SAKAMOTO DAYS", "SAKAMOTO DAYS", "ja", "ko"))
        .as("한국어 규칙은 그대로")
        .isNull();
  }

  @Test
  @DisplayName("SD-39 — 라틴 문자 판정: 섞인 문자는 거짓, 글자 없이 숫자·기호뿐이면 참")
  void detectsLatinLettersOnly() {
    assertThat(TmdbMerge.latinLettersOnly("Dr. STONE")).isTrue();
    assertThat(TmdbMerge.latinLettersOnly("BLEACH 千年血戦篇")).isFalse();
    assertThat(TmdbMerge.latinLettersOnly("86―エイティシックス―")).isFalse();
    assertThat(TmdbMerge.latinLettersOnly("나 혼자만 레벨업")).isFalse();
    assertThat(TmdbMerge.latinLettersOnly("2.43")).isTrue();
  }

  @Test
  @DisplayName("§5.2 6항 — 번역 없는 영화를 다시 받으면 예전에 원제로 저장된 회차 제목 한·영이 null로 바뀐다")
  void clearsStoredUntranslatedMovieEpisodeTitles() {
    LocalDate released = LocalDate.of(2020, 1, 1);
    CowatchEpisode stored = CowatchEpisode.fromTmdb(40L, 1, 1, 1, NOW);
    stored.refreshTmdb("小さな映画", "小さな映画", released, 90);
    Show movie =
        new Show(
            500L,
            "小さな映画",
            "小さな映画",
            "小さな映画",
            "ja",
            List.of(new ShowEpisode(1, 1, null, null, released, 90)),
            0);

    TmdbMerge.Result result =
        TmdbMerge.merge(40L, List.of(stored), movie, LocalDate.of(2026, 9, 29), NOW);

    assertThat(result.created()).isEmpty();
    assertThat(stored.getTitleKo()).isNull();
    assertThat(stored.getTitleEn()).isNull();
  }

  @Test
  @DisplayName("케이스 36 — 빠진 행 사이에 새 회차가 오면 빠진 행도 (시즌, 화) 순 번호를 받는다")
  void numbersMissingRowsInOrder() {
    List<CowatchEpisode> existing = new ArrayList<>();
    existing.add(CowatchEpisode.fromTmdb(12L, 1, 1, 1, NOW));
    existing.add(CowatchEpisode.fromTmdb(12L, 1, 3, 2, NOW));
    Show show =
        new Show(
            1L,
            "작품",
            "Title",
            "原題",
            "ja",
            List.of(
                episode(1, 1, LocalDate.of(2026, 1, 1)), episode(1, 2, LocalDate.of(2026, 1, 8))),
            0);

    TmdbMerge.Result result = TmdbMerge.merge(12L, existing, show, LocalDate.of(2026, 9, 29), NOW);

    assertThat(result.created())
        .singleElement()
        .satisfies(row -> assertThat(row.getCumulativeNumber()).isEqualTo(2));
    assertThat(existing.get(1).isTmdbMissing()).isTrue();
    assertThat(existing.get(1).getCumulativeNumber()).as("빠진 1기 3화도 번호를 받는다").isEqualTo(3);
    assertThat(result.summary().added()).containsExactly(2);
    assertThat(result.summary().tmdbMissing()).containsExactly(3);
  }

  @Test
  @DisplayName("저장 러닝타임 = (분 + 2) × 60, 분이 없거나 0 이하면 없음(SD-4, 케이스 28)")
  void computesStoredRuntime() {
    assertThat(TmdbMerge.storedRuntimeSec(24)).isEqualTo(1_560);
    assertThat(TmdbMerge.storedRuntimeSec(26)).isEqualTo(1_680);
    assertThat(TmdbMerge.storedRuntimeSec(0)).isNull();
    assertThat(TmdbMerge.storedRuntimeSec(null)).isNull();
  }

  // ─────────────────────────── 대조 키·자동 번호·겹침(케이스 188~193) ───────────────────────────

  private static final LocalDate TODAY = LocalDate.of(2026, 9, 29);
  private static final Instant LATER = Instant.parse("2026-10-12T03:00:00Z");

  @Test
  @DisplayName("케이스 188 — 대조 키는 TMDB 원래 번호: 2x1로 고친 1x30 행에 새 제목, 같이보기 번호 그대로, 자동 번호 1x30")
  void matchesByTmdbNumber() {
    List<CowatchEpisode> rows = stored(frieren(38), null);
    CowatchEpisode thirtieth = byTmdb(rows, 30);
    thirtieth.changeNumber(2, 1);
    List<ShowEpisode> episodes = new ArrayList<>(frieren(38).episodes());
    episodes.set(29, new ShowEpisode(1, 30, "새 제목", "New", episodes.get(29).airDate(), 26));

    TmdbMerge.Result result =
        TmdbMerge.merge(12L, rows, withEpisodes(episodes), null, TODAY, LATER);

    assertThat(result.blocked()).isFalse();
    assertThat(result.created()).isEmpty();
    assertThat(thirtieth.getTitleKo()).isEqualTo("새 제목");
    assertThat(thirtieth.getNumberSource()).isEqualTo(NumberSource.MANUAL);
    assertThat(List.of(thirtieth.getSeasonNumber(), thirtieth.getEpisodeNumber()))
        .containsExactly(2, 1);
    assertThat(List.of(thirtieth.getAutoSeasonNumber(), thirtieth.getAutoEpisodeNumber()))
        .containsExactly(1, 30);
  }

  @Test
  @DisplayName("케이스 189 — 직접 추가한 2x11은 대조하지 않아 빠짐 표시가 없고, 통산은 TMDB 38화 뒤 39")
  void skipsManuallyAddedRows() {
    List<CowatchEpisode> rows = stored(frieren(38), null);
    CowatchEpisode added = manual(600L, 2, 11);
    added.renumber(39);
    rows.add(added);

    TmdbMerge.Result result = TmdbMerge.merge(12L, rows, frieren(38), null, TODAY, LATER);

    assertThat(added.isTmdbMissing()).isFalse();
    assertThat(result.summary().tmdbMissing()).isEmpty();
    assertThat(added.getCumulativeNumber()).isEqualTo(39);
    assertThat(added.getUpdatedAt()).as("바꾼 것이 없다").isEqualTo(NOW);
  }

  @Test
  @DisplayName("케이스 190 — 통산은 같이보기 순: 「Seasons」 + 1x10을 3x1로 고치면 1x11은 통산 10, 1x10은 38")
  void numbersCumulativeByDisplayOrder() {
    List<CowatchEpisode> rows = stored(frieren(38), null);
    byTmdb(rows, 10).changeNumber(3, 1);

    TmdbMerge.Result result = TmdbMerge.merge(12L, rows, frieren(38), seasons(), TODAY, LATER);

    assertThat(result.blocked()).isFalse();
    assertThat(result.renumbered()).as("1x29~1x38이 2시즌으로").isEqualTo(10);
    assertThat(byTmdb(rows, 11).getCumulativeNumber()).isEqualTo(10);
    assertThat(byTmdb(rows, 10).getCumulativeNumber()).isEqualTo(38);
    assertThat(byTmdb(rows, 29).getCumulativeNumber()).isEqualTo(28);
    assertThat(List.of(byTmdb(rows, 29).getSeasonNumber(), byTmdb(rows, 29).getEpisodeNumber()))
        .containsExactly(2, 1);
  }

  @Test
  @DisplayName(
      "케이스 191 — US-9.5: 1x30을 2x1로 고친 뒤 「Seasons」면 2x1에 [530(1x30), 529(1x29)], 아무 행도 바꾸지 않는다")
  void blocksGroupThatCollidesWithManualNumber() {
    List<CowatchEpisode> rows = stored(frieren(38), null);
    byTmdb(rows, 30).changeNumber(2, 1);

    TmdbMerge.Result result = TmdbMerge.merge(12L, rows, frieren(38), seasons(), TODAY, LATER);

    assertThat(result.blocked()).isTrue();
    assertThat(EpisodeNumbering.toProblemProperty(result.conflicts()))
        .containsExactly(
            Map.of(
                "seasonNumber",
                2,
                "episodeNumber",
                1,
                "episodes",
                List.of(conflictRow(530L, 1, 30), conflictRow(529L, 1, 29))));
    assertThat(result.created()).isEmpty();
    CowatchEpisode twentyNinth = byTmdb(rows, 29);
    assertThat(List.of(twentyNinth.getSeasonNumber(), twentyNinth.getAutoSeasonNumber()))
        .containsExactly(1, 1);
    assertThat(rows).allSatisfy(row -> assertThat(row.getUpdatedAt()).isEqualTo(NOW));
  }

  @Test
  @DisplayName(
      "케이스 191 — US-10.3: 직접 추가 2x11 뒤 TMDB 1x39가 방영되면 2x11에 [직접 추가, 새 회차(ID null)], 새 행 없음")
  void blocksNewEpisodeThatCollidesWithManuallyAdded() {
    List<CowatchEpisode> rows = stored(frieren(38), seasons());
    rows.add(manual(600L, 2, 11));

    TmdbMerge.Result result = TmdbMerge.merge(12L, rows, frieren(39), seasons(), TODAY, LATER);

    assertThat(result.blocked()).isTrue();
    assertThat(result.created()).isEmpty();
    Map<String, Object> newcomer = new java.util.LinkedHashMap<>();
    newcomer.put("cowatchEpisodeId", null);
    newcomer.put("tmdbSeasonNumber", 1);
    newcomer.put("tmdbEpisodeNumber", 39);
    Map<String, Object> added = new java.util.LinkedHashMap<>();
    added.put("cowatchEpisodeId", 600L);
    added.put("tmdbSeasonNumber", null);
    added.put("tmdbEpisodeNumber", null);
    assertThat(EpisodeNumbering.toProblemProperty(result.conflicts()))
        .singleElement()
        .satisfies(
            conflict -> {
              assertThat(conflict.get("seasonNumber")).isEqualTo(2);
              assertThat(conflict.get("episodeNumber")).isEqualTo(11);
              assertThat(conflict.get("episodes")).isEqualTo(List.of(added, newcomer));
            });
  }

  @Test
  @DisplayName("케이스 192 — TMDB에서 빠진 1x38은 「Seasons」를 골라도 번호 그대로, 1x29~1x37은 2x1~2x9")
  void keepsNumbersOfMissingRows() {
    List<CowatchEpisode> rows = stored(frieren(38), null);

    TmdbMerge.Result result = TmdbMerge.merge(12L, rows, frieren(37), seasons(), TODAY, LATER);

    CowatchEpisode last = byTmdb(rows, 38);
    assertThat(result.blocked()).isFalse();
    assertThat(last.isTmdbMissing()).isTrue();
    assertThat(
            List.of(last.getSeasonNumber(), last.getEpisodeNumber(), last.getAutoEpisodeNumber()))
        .containsExactly(1, 38, 38);
    assertThat(List.of(byTmdb(rows, 37).getSeasonNumber(), byTmdb(rows, 37).getEpisodeNumber()))
        .containsExactly(2, 9);
  }

  @Test
  @DisplayName("케이스 193 — 같은 TMDB·그룹 응답으로 두 번 병합하면 두 번째는 바뀐 행이 없다")
  void isStableForTheSameResponse() {
    List<CowatchEpisode> rows = stored(frieren(38), null);
    TmdbMerge.merge(12L, rows, frieren(38), seasons(), TODAY, NOW);
    List<String> before = rows.stream().map(TmdbMergeTest::numbers).toList();

    TmdbMerge.Result again = TmdbMerge.merge(12L, rows, frieren(38), seasons(), TODAY, LATER);

    assertThat(again.created()).isEmpty();
    assertThat(again.renumbered()).isZero();
    assertThat(rows.stream().map(TmdbMergeTest::numbers).toList()).isEqualTo(before);
    assertThat(rows).allSatisfy(row -> assertThat(row.getUpdatedAt()).isEqualTo(NOW));
  }

  /** 프리렌 1시즌 {@code count}화 — 2023-09-29부터 매주, 26분. */
  private static Show frieren(int count) {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int number = 1; number <= count; number++) {
      episodes.add(
          new ShowEpisode(
              1,
              number,
              number + "화",
              "Ep " + number,
              LocalDate.of(2023, 9, 29).plusWeeks(number - 1),
              26));
    }
    return withEpisodes(episodes);
  }

  private static Show withEpisodes(List<ShowEpisode> episodes) {
    return new Show(209_867L, "장송의 프리렌", "Frieren", "葬送のフリーレン", "ja", List.copyOf(episodes), 26);
  }

  private static Map<EpisodeNumber, EpisodeNumber> seasons() {
    return EpisodeGroupNumbering.evaluate(TmdbGroupFixtures.frierenGroup(TmdbGroupFixtures.SEASONS))
        .numbers();
  }

  /** 저장된 행 — 빈 작품에 병합해 만들고 회차 ID = 500 + TMDB 화(SPEC §1 픽스처)를 준다. */
  private static List<CowatchEpisode> stored(Show show, Map<EpisodeNumber, EpisodeNumber> grouped) {
    TmdbMerge.Result result = TmdbMerge.merge(12L, List.of(), show, grouped, TODAY, NOW);
    List<CowatchEpisode> rows = new ArrayList<>(result.created());
    rows.forEach(row -> ReflectionTestUtils.setField(row, "id", 500L + row.getTmdbEpisodeNumber()));
    return rows;
  }

  private static CowatchEpisode manual(long id, int season, int episode) {
    CowatchEpisode row =
        CowatchEpisode.manuallyAdded(12L, season, episode, 0, 1_500, null, null, null, NOW);
    ReflectionTestUtils.setField(row, "id", id);
    return row;
  }

  private static CowatchEpisode byTmdb(List<CowatchEpisode> rows, int tmdbEpisode) {
    return rows.stream()
        .filter(row -> Integer.valueOf(tmdbEpisode).equals(row.getTmdbEpisodeNumber()))
        .findFirst()
        .orElseThrow();
  }

  private static Map<String, Object> conflictRow(long id, int season, int episode) {
    return Map.of("cowatchEpisodeId", id, "tmdbSeasonNumber", season, "tmdbEpisodeNumber", episode);
  }

  private static String numbers(CowatchEpisode row) {
    return "%d:%dx%d/%dx%d#%d"
        .formatted(
            row.getId(),
            row.getSeasonNumber(),
            row.getEpisodeNumber(),
            row.getAutoSeasonNumber(),
            row.getAutoEpisodeNumber(),
            row.getCumulativeNumber());
  }

  private static ShowEpisode episode(int season, int number, LocalDate airDate) {
    return new ShowEpisode(season, number, number + "화", "Ep " + number, airDate, 24);
  }
}
