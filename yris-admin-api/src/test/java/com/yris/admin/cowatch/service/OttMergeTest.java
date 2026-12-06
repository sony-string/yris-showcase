package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.cowatch.service.OttMerge.Collected;
import com.yris.admin.cowatch.service.OttMerge.FillPlan;
import com.yris.admin.cowatch.service.OttMerge.Slot;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Media;
import com.yris.admin.crossdb.cowatch.entity.CowatchOttTitle;
import com.yris.admin.crossdb.cowatch.entity.FoundBy;
import com.yris.admin.crossdb.cowatch.entity.LinkSource;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.crossdb.cowatch.entity.TvingVersion;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * OTT 공용 병합의 모서리(SPEC-FDH-409-admin §5.2) — 넷플릭스 규칙(SPEC-FDH-230 케이스 58~61·64·65·70~72·71b·79, 회귀
 * A40)과 TVING 시작 커서(A10·A11).
 *
 * <p>SD-19의 대가(가운데를 못 찾으면 당겨짐, 뗀 자동 링크가 다시 끼워짐)는 고치지 않고 이 테스트로 고정한다.
 */
class OttMergeTest {

  private static final Instant NOW = Instant.parse("2026-11-03T03:00:00Z");
  private static final long TITLE_ID = 17L;

  @Nested
  @DisplayName("넷플릭스 — 커서는 늘 통산 1")
  class Netflix {

    @Test
    @DisplayName("케이스 58 — 두 번째 작품은 남은 빈 회차에 이어 끼우고 직접 링크 칸은 건너뛴다")
    void secondTitleContinuesAfterFirst() {
      List<Slot> slots = slots(38);
      link(slots.get(29), "81799999", 1L, LinkSource.MANUAL);
      CowatchOttTitle first = netflix(1L, 81_726_714L);
      CowatchOttTitle second = netflix(2L, 81_726_715L);

      OttMerge.fill(slots, first, collected(ids(1, 28)), Set.of(), 0, NOW);
      FillPlan plan = OttMerge.fill(slots, second, collected(ids(29, 38)), Set.of(), 0, NOW);

      assertThat(slots.get(27).videoId()).isEqualTo(video(28));
      assertThat(slots.get(28).videoId()).isEqualTo(video(29));
      assertThat(slots.get(29).videoId()).as("직접 링크 칸 그대로").isEqualTo("81799999");
      assertThat(slots.get(30).videoId()).isEqualTo(video(30));
      assertThat(plan.leftovers()).containsExactly(video(38));
    }

    @Test
    @DisplayName("케이스 59 — 넷플릭스 40화·빈 38이면 38 끼우고 남는 회차 2개")
    void recordsLeftovers() {
      List<Slot> slots = slots(38);
      CowatchOttTitle title = netflix(1L, 81_726_714L);

      FillPlan plan = OttMerge.fill(slots, title, collected(ids(1, 40)), Set.of(), 0, NOW);

      assertThat(plan.assignments()).hasSize(38);
      assertThat(title.getLeftoverVideoIds()).containsExactly(video(39), video(40));
      assertThat(OttMerge.unsaved(slots)).hasSize(38);
    }

    @Test
    @DisplayName("케이스 60 — 넷플릭스 36화·빈 38이면 37·38화가 빈 칸")
    void leavesTailEmpty() {
      List<Slot> slots = slots(38);

      OttMerge.fill(slots, netflix(1L, 81_726_714L), collected(ids(1, 36)), Set.of(), 0, NOW);

      assertThat(slots.get(36).link()).isNull();
      assertThat(slots.get(37).link()).isNull();
    }

    @Test
    @DisplayName("케이스 61 — [결함 고정] 26~28화를 못 찾으면 29화 ID가 26화 칸에 들어간다")
    void pullsLinksForwardWhenMiddleIsMissing() {
      List<Slot> slots = slots(38);
      List<String> uploaded = new ArrayList<>(ids(1, 25));
      uploaded.addAll(ids(29, 38));

      OttMerge.fill(slots, netflix(1L, 81_726_714L), collected(uploaded), Set.of(), 0, NOW);

      assertThat(slots.get(25).videoId()).isEqualTo(video(29));
    }

    @Test
    @DisplayName("케이스 65 — TMDB에서 빠진 빈 행에는 끼우지 않는다")
    void skipsTmdbMissingRows() {
      List<Slot> slots = slots(3);
      slots.get(1).episode().markTmdbMissing(true);

      OttMerge.fill(slots, netflix(1L, 81_726_714L), collected(ids(1, 2)), Set.of(), 0, NOW);

      assertThat(slots.get(1).link()).isNull();
      assertThat(slots.get(2).videoId()).isEqualTo(video(2));
      assertThat(OttMerge.fillableCount(slots)).isZero();
    }

    @Test
    @DisplayName("케이스 64 — 다른 같이보기 작품이 쓰는 ID는 건너뛰고 세며 남는 회차에 넣지 않는다")
    void skipsIdsUsedByOtherTitles() {
      List<Slot> slots = slots(10);
      CowatchOttTitle title = netflix(1L, 81_726_714L);

      FillPlan plan =
          OttMerge.fill(slots, title, collected(ids(1, 38)), Set.copyOf(ids(1, 28)), 0, NOW);

      assertThat(plan.inUseSkipped()).isEqualTo(28);
      assertThat(slots.getFirst().videoId()).isEqualTo(video(29));
      assertThat(title.getLeftoverVideoIds()).isEmpty();
    }

    @Test
    @DisplayName("케이스 70 — 25화 ID가 빠지면 사라짐·출처 유지·26~38화 제자리, 다시 나오면 25화로 복구")
    void marksGoneAndRestoresInPlace() {
      List<Slot> slots = slots(38);
      CowatchOttTitle title = netflix(1L, 81_726_714L);
      OttMerge.fill(slots, title, collected(ids(1, 38)), Set.of(), 0, NOW);
      List<String> without25 = new ArrayList<>(ids(1, 24));
      without25.addAll(ids(26, 38));
      Map<Long, Collected> uploaded = Map.of(1L, collected(without25));

      List<Integer> gone = OttMerge.markGone(slots, List.of(title), uploaded);
      OttMerge.restore(slots, List.of(title), uploaded, Set.of());
      FillPlan plan = OttMerge.fill(slots, title, uploaded.get(1L), Set.of(), 0, NOW);

      assertThat(gone).containsExactly(25);
      CowatchEpisodeLink row25 = slots.get(24).link();
      assertThat(row25.getVideoId()).isNull();
      assertThat(row25.getGoneVideoId()).isEqualTo(video(25));
      assertThat(row25.getOttTitleRef()).isEqualTo(1L);
      assertThat(slots.get(25).videoId()).isEqualTo(video(26));
      assertThat(slots.get(37).videoId()).isEqualTo(video(38));
      assertThat(plan.assignments()).isEmpty();

      Map<Long, Collected> back = Map.of(1L, collected(ids(1, 38)));
      assertThat(OttMerge.markGone(slots, List.of(title), back)).isEmpty();
      assertThat(OttMerge.restore(slots, List.of(title), back, Set.of()).returned())
          .containsExactly(25);
      assertThat(row25.getVideoId()).isEqualTo(video(25));
      assertThat(row25.getLinkSource()).isEqualTo(LinkSource.AUTO);
    }

    @Test
    @DisplayName("사라진 행은 빈 칸이 아니다 — 다른 ID가 그 칸에 끼워지지 않고 복구 자리를 지킨다")
    void goneRowIsNotFillable() {
      List<Slot> slots = slots(3);
      CowatchOttTitle title = netflix(1L, 81_726_714L);
      OttMerge.fill(slots, title, collected(ids(1, 2)), Set.of(), 0, NOW);
      slots.get(1).link().markGone();

      OttMerge.fill(slots, title, collected(List.of(video(1), video(3))), Set.of(), 0, NOW);

      assertThat(slots.get(1).link().getGoneVideoId()).isEqualTo(video(2));
      assertThat(slots.get(2).videoId()).isEqualTo(video(3));
    }

    @Test
    @DisplayName("케이스 71 — 직접 링크 답의 parentShowId가 null·다른 작품이면 사라짐, 다음 수집에 T면 MANUAL로 복구")
    void manualLinkGoesAndReturns() {
      for (Long answered : Arrays.asList(null, 81_000_000L)) {
        List<Slot> slots = slots(2);
        CowatchOttTitle title = netflix(1L, 81_726_714L);
        link(slots.get(1), "81799999", 1L, LinkSource.MANUAL);

        Map<Long, Collected> dead =
            Map.of(
                1L,
                Collected.netflix(longs(ids(1, 1)), answers(check(81_799_999L, answered, null))));
        assertThat(OttMerge.markGone(slots, List.of(title), dead))
            .as("parentShowId %s", answered)
            .containsExactly(2);
        assertThat(slots.get(1).link().getGoneVideoId()).isEqualTo("81799999");

        Map<Long, Collected> alive =
            Map.of(
                1L,
                Collected.netflix(
                    longs(ids(1, 1)), answers(check(81_799_999L, 81_726_714L, "Episode"))));
        assertThat(OttMerge.restore(slots, List.of(title), alive, Set.of()).returned())
            .containsExactly(2);
        assertThat(slots.get(1).videoId()).isEqualTo("81799999");
        assertThat(slots.get(1).link().getLinkSource()).isEqualTo(LinkSource.MANUAL);
      }
    }

    @Test
    @DisplayName("케이스 71b — 확인 대상의 답이 없으면 그대로, 대상 밖 답은 무시, type은 보지 않는다")
    void readsOnlyAnswersOfTargets() {
      List<Slot> slots = slots(4);
      CowatchOttTitle title = netflix(1L, 81_726_714L);
      link(slots.get(0), video(1), 1L, LinkSource.AUTO);
      link(slots.get(1), "81799902", 1L, LinkSource.MANUAL);
      link(slots.get(2), "81799903", 1L, LinkSource.MANUAL);
      slots.get(2).link().markGone();
      link(slots.get(3), "81799904", 1L, LinkSource.MANUAL);

      Map<Long, Collected> uploaded =
          Map.of(
              1L,
              Collected.netflix(
                  List.of(),
                  answers(
                      check(81_700_001L, 81_726_714L, "Episode"),
                      check(81_799_904L, 81_726_714L, "Movie"))));

      assertThat(OttMerge.markGone(slots, List.of(title), uploaded)).containsExactly(1);
      assertThat(OttMerge.restore(slots, List.of(title), uploaded, Set.of()).returned()).isEmpty();
      assertThat(slots.get(1).videoId()).as("답 없는 링크 행은 그대로").isEqualTo("81799902");
      assertThat(slots.get(2).link().getGoneVideoId()).as("답 없는 사라진 행").isEqualTo("81799903");
      assertThat(slots.get(2).videoId()).isNull();
      assertThat(slots.get(3).videoId()).as("type은 보지 않는다").isEqualTo("81799904");
    }

    @Test
    @DisplayName("케이스 72 — [결함 고정] 뗀 자동 링크는 다음 다시 수집에서 다시 끼워진다")
    void refillsClearedAutoLink() {
      List<Slot> slots = slots(3);
      CowatchOttTitle title = netflix(1L, 81_726_714L);
      OttMerge.fill(slots, title, collected(ids(1, 3)), Set.of(), 0, NOW);
      slots.get(1).clear();

      OttMerge.fill(slots, title, collected(ids(1, 3)), Set.of(), 0, NOW);

      assertThat(slots.get(1).videoId()).isEqualTo(video(2));
    }

    @Test
    @DisplayName("케이스 79 — 사라진 ID가 같은 작품 다른 칸에 있으면 되돌리지 않고 옛 칸을 빈 칸으로 만든다")
    void clearsGoneMarkWhenIdIsUsedHere() {
      List<Slot> slots = slots(3);
      CowatchOttTitle title = netflix(1L, 81_726_714L);
      link(slots.get(0), video(9), 1L, LinkSource.AUTO);
      CowatchEpisodeLink gone = slots.get(0).link();
      gone.markGone();
      link(slots.get(2), video(9), 1L, LinkSource.MANUAL);

      OttMerge.Restored restored =
          OttMerge.restore(
              slots, List.of(title), Map.of(1L, collected(List.of(video(9)))), Set.of());

      assertThat(restored.returned()).isEmpty();
      assertThat(restored.removed()).containsExactly(gone);
      assertThat(slots.get(0).link()).isNull();
    }

    @Test
    @DisplayName("다른 같이보기 작품이 그 ID를 쓰면 되돌리지 않고 사라짐 표시를 남긴다")
    void keepsGoneMarkWhenOtherTitleUsesId() {
      List<Slot> slots = slots(1);
      CowatchOttTitle title = netflix(1L, 81_726_714L);
      link(slots.getFirst(), video(1), 1L, LinkSource.AUTO);
      slots.getFirst().link().markGone();

      OttMerge.Restored restored =
          OttMerge.restore(
              slots, List.of(title), Map.of(1L, collected(List.of(video(1)))), Set.of(video(1)));

      assertThat(restored.returned()).isEmpty();
      assertThat(slots.getFirst().link().getGoneVideoId()).isEqualTo(video(1));
    }
  }

  @Nested
  @DisplayName("TVING — 시작 커서·사라짐·길이")
  class Tving {

    @Test
    @DisplayName("A10 — TVING 없음, 1기 start null이면 통산 1(4127)부터 24칸")
    void startsAtFirstWithoutPrevious() {
      List<Slot> slots = slots(47);
      CowatchOttTitle first = tving(11L, "P001336142", null);
      OttMerge.StartCursor cursor = new OttMerge.StartCursor();

      int start = cursor.startOf(OttMerge.indexOf(slots, first.getStartCowatchEpisodeId()));
      FillPlan plan = OttMerge.fill(slots, first, tvingCollected(24), Set.of(), start, NOW);

      assertThat(start).isZero();
      assertThat(plan.assignments().keySet()).containsExactlyElementsOf(range(0, 23));
      assertThat(slots.get(0).episode().getId()).isEqualTo(4127L);
    }

    @Test
    @DisplayName("A11 — 저장 시작 회차가 지운 회차면 비었을 때처럼 앞 작품 다음, 오류 없음")
    void deletedStartBehavesLikeEmpty() {
      List<Slot> slots = slots(48);
      slots.remove(24); // 4151 — 지운 직접 추가 회차는 칸이 없다
      CowatchOttTitle first = tving(11L, "P001336142", 4127L);
      CowatchOttTitle second = tving(12L, "P001733984", 4151L);
      OttMerge.StartCursor cursor = new OttMerge.StartCursor();
      int firstStart = cursor.startOf(OttMerge.indexOf(slots, first.getStartCowatchEpisodeId()));
      OttMerge.fill(slots, first, tvingCollected(24), Set.of(), firstStart, NOW);
      cursor.advance(firstStart, OttMerge.lastSourceIndex(slots, 11L));

      assertThat(OttMerge.indexOf(slots, 4151L)).as("지운 회차는 칸이 없다").isNull();
      int secondStart = cursor.startOf(OttMerge.indexOf(slots, second.getStartCowatchEpisodeId()));

      assertThat(slots.get(secondStart).episode().getId()).as("1기 마지막(4150) 다음").isEqualTo(4152L);
    }

    @Test
    @DisplayName("§5.2 — 앞 작품 행이 없으면 앞 작품의 시작 위치에서 시작한다")
    void previousWithoutRowsUsesItsStart() {
      OttMerge.StartCursor cursor = new OttMerge.StartCursor();
      cursor.advance(25, -1);

      assertThat(cursor.startOf(null)).isEqualTo(25);
      assertThat(cursor.startOf(3)).as("저장 시작 회차가 있으면 그 회차").isEqualTo(3);
    }

    @Test
    @DisplayName("§5.2 — TVING은 목록에 없으면 직접 링크도 사라짐, 다시 오면 같은 종류로 돌아옴")
    void manualLinkGoesWhenMissing() {
      List<Slot> slots = slots(2);
      CowatchOttTitle title = tving(11L, "P001743574", null);
      link(slots.get(1), "E004200018", 11L, LinkSource.MANUAL);

      Map<Long, Collected> missing = Map.of(11L, Collected.tving(List.of(), Map.of()));
      assertThat(OttMerge.markGone(slots, List.of(title), missing)).containsExactly(2);
      assertThat(slots.get(1).link().getGoneVideoId()).isEqualTo("E004200018");

      Map<Long, Collected> back = Map.of(11L, Collected.tving(List.of("E004200018"), Map.of()));
      assertThat(OttMerge.restore(slots, List.of(title), back, Set.of()).returned())
          .containsExactly(2);
      assertThat(slots.get(1).link().getLinkSource()).isEqualTo(LinkSource.MANUAL);
    }

    @Test
    @DisplayName("§5.2 — 목록에 있는 링크 행은 길이·구간을 목록 값으로 덮는다, 새 행은 목록 값으로 만든다")
    void refreshesMediaFromList() {
      List<Slot> slots = slots(2);
      CowatchOttTitle title = tving(11L, "P001336142", null);
      Media first = new Media(1446, new CowatchEpisodeLink.Span(0, 11), null);
      Collected uploaded =
          Collected.tving(
              List.of("E003278306", "E003285159"),
              Map.of("E003278306", first, "E003285159", new Media(1440, null, null)));
      OttMerge.fill(slots, title, uploaded, Set.of(), 0, NOW);
      assertThat(slots.get(0).link().media()).isEqualTo(first);

      Collected changed =
          Collected.tving(
              List.of("E003278306", "E003285159"),
              Map.of("E003278306", new Media(1500, null, null)));
      List<CowatchEpisodeLink> touched =
          OttMerge.refreshMedia(slots, List.of(title), Map.of(11L, changed));

      assertThat(slots.get(0).link().getRuntimeSec()).isEqualTo(1500);
      assertThat(slots.get(0).link().getOpeningStartSec()).isNull();
      assertThat(slots.get(1).link().getRuntimeSec()).as("값이 없으면 null로 덮는다").isNull();
      assertThat(touched).hasSize(2);
    }
  }

  @Nested
  @DisplayName("쿠팡플레이 — TVING과 같은 규칙(cowatch-extension#66)")
  class CoupangPlay {

    private static final String E1 = "21d1ec6a-7c50-402e-acda-8bf722bf65af";
    private static final String E2 = "21d1ec6a-7c50-402e-acda-8bf722bf65b0";

    @Test
    @DisplayName("목록에 없으면 직접 링크도 사라짐(답 없음), 다시 오면 같은 종류로 돌아옴")
    void manualLinkGoesWhenMissing() {
      List<Slot> slots = slots(2);
      CowatchOttTitle title = coupangPlay(21L, null);
      slots
          .get(1)
          .replace(
              CowatchEpisodeLink.linked(
                  slots.get(1).episode().getId(),
                  Provider.COUPANG_PLAY,
                  E2,
                  21L,
                  LinkSource.MANUAL,
                  Media.NONE,
                  NOW));

      Map<Long, Collected> missing = Map.of(21L, Collected.coupangPlay(List.of(), Map.of()));
      assertThat(OttMerge.markGone(slots, List.of(title), missing)).containsExactly(2);
      assertThat(slots.get(1).link().getGoneVideoId()).isEqualTo(E2);

      Map<Long, Collected> back = Map.of(21L, Collected.coupangPlay(List.of(E2), Map.of()));
      assertThat(OttMerge.restore(slots, List.of(title), back, Set.of()).returned())
          .containsExactly(2);
      assertThat(slots.get(1).link().getLinkSource()).isEqualTo(LinkSource.MANUAL);
    }

    @Test
    @DisplayName("목록의 길이로 새 행을 만들고, 다시 수집하면 길이를 덮는다(구간은 늘 없음)")
    void refreshesRuntimeFromList() {
      List<Slot> slots = slots(2);
      CowatchOttTitle title = coupangPlay(21L, null);
      Collected uploaded =
          Collected.coupangPlay(
              List.of(E1, E2),
              Map.of(E1, new Media(1440, null, null), E2, new Media(1420, null, null)));
      OttMerge.fill(slots, title, uploaded, Set.of(), 0, NOW);
      assertThat(slots.get(0).link().getProvider()).isEqualTo(Provider.COUPANG_PLAY);
      assertThat(slots.get(0).link().getRuntimeSec()).isEqualTo(1440);

      Collected changed =
          Collected.coupangPlay(List.of(E1, E2), Map.of(E1, new Media(1450, null, null)));
      List<CowatchEpisodeLink> touched =
          OttMerge.refreshMedia(slots, List.of(title), Map.of(21L, changed));
      assertThat(slots.get(0).link().getRuntimeSec()).isEqualTo(1450);
      assertThat(slots.get(1).link().getRuntimeSec()).as("값이 없으면 null로 덮는다").isNull();
      assertThat(touched).hasSize(2);
    }
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  /** 회차 4127부터 통산 순 칸. */
  private static List<Slot> slots(int count) {
    List<Slot> slots = new ArrayList<>();
    for (int number = 1; number <= count; number++) {
      CowatchEpisode row = CowatchEpisode.fromTmdb(TITLE_ID, 1, number, number, NOW);
      ReflectionTestUtils.setField(row, "id", 4126L + number);
      slots.add(new Slot(row, null));
    }
    return slots;
  }

  private static void link(Slot slot, String videoId, long ref, LinkSource source) {
    slot.replace(
        CowatchEpisodeLink.linked(
            slot.episode().getId(),
            videoId.startsWith("E") ? Provider.TVING : Provider.NETFLIX,
            videoId,
            ref,
            source,
            Media.NONE,
            NOW));
  }

  private static Collected collected(List<String> videoIds) {
    return Collected.netflix(longs(videoIds), Map.of());
  }

  private static Collected tvingCollected(int count) {
    return Collected.tving(
        IntStream.rangeClosed(1, count).mapToObj("E0033000%02d"::formatted).toList(), Map.of());
  }

  private static ManualCheck check(long videoId, Long parentShowId, String type) {
    return new ManualCheck(videoId, parentShowId, type);
  }

  private static Map<Long, ManualCheck> answers(ManualCheck... checks) {
    Map<Long, ManualCheck> answers = new LinkedHashMap<>();
    for (ManualCheck check : checks) {
      answers.put(check.videoId(), check);
    }
    return answers;
  }

  private static CowatchOttTitle netflix(long id, long netflixTitleId) {
    CowatchOttTitle title =
        CowatchOttTitle.netflix(TITLE_ID, netflixTitleId, FoundBy.WIKIDATA, (int) id, false);
    ReflectionTestUtils.setField(title, "id", id);
    return title;
  }

  private static CowatchOttTitle tving(long id, String tvingTitleId, Long start) {
    CowatchOttTitle title =
        CowatchOttTitle.tving(
            TITLE_ID, tvingTitleId, TvingVersion.SUB, "T100003269", start, (int) id, false);
    ReflectionTestUtils.setField(title, "id", id);
    return title;
  }

  private static CowatchOttTitle coupangPlay(long id, Long start) {
    CowatchOttTitle title =
        CowatchOttTitle.coupangPlay(
            TITLE_ID, "84b84af0-277f-4e7f-b936-11c5825c005d", start, (int) id, false);
    ReflectionTestUtils.setField(title, "id", id);
    return title;
  }

  private static String video(int number) {
    return Long.toString(81_700_000L + number);
  }

  private static List<String> ids(int from, int to) {
    return IntStream.rangeClosed(from, to).mapToObj(OttMergeTest::video).toList();
  }

  private static List<Long> longs(List<String> ids) {
    return ids.stream().map(Long::valueOf).toList();
  }

  private static List<Integer> range(int from, int to) {
    return IntStream.rangeClosed(from, to).boxed().toList();
  }
}
