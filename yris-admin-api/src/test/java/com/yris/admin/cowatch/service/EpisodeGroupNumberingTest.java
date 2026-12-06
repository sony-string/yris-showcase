package com.yris.admin.cowatch.service;

import static com.yris.admin.cowatch.service.TmdbGroupFixtures.COURS;
import static com.yris.admin.cowatch.service.TmdbGroupFixtures.SEASONS;
import static com.yris.admin.cowatch.service.TmdbGroupFixtures.STORY_ARCS;
import static com.yris.admin.cowatch.service.TmdbGroupFixtures.frierenGroup;
import static com.yris.admin.cowatch.service.TmdbGroupFixtures.group;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.cowatch.service.EpisodeGroupNumbering.Evaluation;
import com.yris.admin.cowatch.service.EpisodeGroupNumbering.SeasonCount;
import com.yris.admin.cowatch.service.EpisodeGroupNumbering.Unusable;
import com.yris.admin.cowatch.service.TmdbTvClient.EpisodeGroup;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupEpisode;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupPart;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 그룹 판정과 자동 번호(SPEC §5.6 1~3항, 케이스 184~187) — 프리렌 그룹은 TMDB 실데이터를 줄인 픽스처다. */
class EpisodeGroupNumberingTest {

  @Test
  @DisplayName("케이스 184 — 「Seasons」: 특별편 묶음은 빠지고 1x1~1x28은 그대로, 1x29~1x38은 2x1~2x10")
  void numbersFrierenSeasons() {
    EpisodeGroup seasons = frierenGroup(SEASONS);
    assertThat(seasons.parts())
        .as("배열이 order 순이 아니다(Season 1·Specials·Season 2)")
        .extracting(GroupPart::order)
        .containsExactly(1, 0, 2);

    Evaluation evaluation = EpisodeGroupNumbering.evaluate(seasons);

    assertThat(evaluation.usable()).isTrue();
    assertThat(evaluation.seasons())
        .containsExactly(new SeasonCount(1, 28), new SeasonCount(2, 10));
    assertThat(evaluation.numbers()).hasSize(38);
    for (int episode = 1; episode <= 28; episode++) {
      assertThat(evaluation.numbers().get(number(1, episode))).isEqualTo(number(1, episode));
    }
    for (int episode = 29; episode <= 38; episode++) {
      assertThat(evaluation.numbers().get(number(1, episode))).isEqualTo(number(2, episode - 28));
    }
    assertThat(evaluation.listed()).as("특별편도 그룹에 있는 회차로 센다").contains(number(0, 1));
  }

  @Test
  @DisplayName("케이스 184 — 다른 프리렌 그룹도 묶음 순위로 매긴다: 「Cours」 16·12·10, 「Story Arcs」 일곱 시즌")
  void numbersOtherFrierenGroups() {
    Evaluation cours = EpisodeGroupNumbering.evaluate(frierenGroup(COURS));
    Evaluation arcs = EpisodeGroupNumbering.evaluate(frierenGroup(STORY_ARCS));

    assertThat(cours.seasons())
        .containsExactly(new SeasonCount(1, 16), new SeasonCount(2, 12), new SeasonCount(3, 10));
    assertThat(cours.numbers().get(number(1, 17))).isEqualTo(number(2, 1));
    assertThat(arcs.seasons())
        .extracting(SeasonCount::episodeCount)
        .containsExactly(6, 5, 6, 11, 5, 3, 2);
    assertThat(arcs.numbers().get(number(1, 38))).isEqualTo(number(7, 2));
  }

  @Test
  @DisplayName("케이스 185 — 묶음 order 3·7은 시즌 1·2로 빈틈없이, 같은 order 회차는 TMDB 시즌·화 순")
  void ranksInsteadOfOrderValues() {
    EpisodeGroup gapped =
        new EpisodeGroup(
            "g",
            "gapped",
            6,
            List.of(
                new GroupPart(7, List.of(episode(1, 3, 0), episode(1, 4, 0))),
                new GroupPart(3, List.of(episode(1, 2, 5), episode(1, 1, 5)))));

    Evaluation evaluation = EpisodeGroupNumbering.evaluate(gapped);

    assertThat(evaluation.numbers())
        .containsEntry(number(1, 1), number(1, 1))
        .containsEntry(number(1, 2), number(1, 2))
        .containsEntry(number(1, 3), number(2, 1))
        .containsEntry(number(1, 4), number(2, 2));
  }

  @Test
  @DisplayName(
      "케이스 186 — 섞인 묶음은 MIXED_SPECIALS, 두 묶음에 든 회차는 DUPLICATE_EPISODE, 본편 묶음 없음은 NO_MAIN_EPISODES, 섞임이 먼저")
  void judgesUnusableGroups() {
    EpisodeGroup mixed =
        new EpisodeGroup(
            "m",
            "mixed",
            6,
            List.of(new GroupPart(1, List.of(episode(0, 1, 0), episode(1, 1, 1)))));
    EpisodeGroup duplicated = group("d", new int[] {1, 1, 1, 5}, new int[] {2, 1, 5, 8});
    EpisodeGroup specialsOnly =
        new EpisodeGroup(
            "s",
            "specials",
            6,
            List.of(new GroupPart(0, List.of(episode(0, 1, 0))), new GroupPart(1, List.of())));
    EpisodeGroup both =
        new EpisodeGroup(
            "b",
            "both",
            6,
            List.of(
                new GroupPart(1, List.of(episode(1, 1, 0), episode(1, 1, 1))),
                new GroupPart(2, List.of(episode(0, 1, 0), episode(1, 2, 1)))));

    assertThat(EpisodeGroupNumbering.evaluate(mixed).unusable()).isEqualTo(Unusable.MIXED_SPECIALS);
    assertThat(EpisodeGroupNumbering.evaluate(duplicated).unusable())
        .isEqualTo(Unusable.DUPLICATE_EPISODE);
    assertThat(EpisodeGroupNumbering.evaluate(specialsOnly).unusable())
        .isEqualTo(Unusable.NO_MAIN_EPISODES);
    assertThat(EpisodeGroupNumbering.evaluate(both).unusable()).isEqualTo(Unusable.MIXED_SPECIALS);
    for (EpisodeGroup group : List.of(mixed, duplicated, specialsOnly, both)) {
      Evaluation evaluation = EpisodeGroupNumbering.evaluate(group);
      assertThat(evaluation.seasons()).isEmpty();
      assertThat(evaluation.numbers()).isEmpty();
    }
  }

  @Test
  @DisplayName(
      "케이스 187 — 그룹에 없는 본편: 「Cours」 뒤 1x49·1x50은 4x13·4x14, 앞 회차가 없으면 TMDB 번호, 그룹에만 있는 회차는 자동 번호가 없다")
  void continuesUngroupedEpisodes() {
    EpisodeGroup cours =
        group(
            "c",
            new int[] {1, 1, 1, 12},
            new int[] {2, 1, 13, 24},
            new int[] {3, 1, 25, 36},
            new int[] {4, 1, 37, 48},
            new int[] {5, 1, 99, 99});
    Map<EpisodeNumber, EpisodeNumber> grouped = EpisodeGroupNumbering.evaluate(cours).numbers();
    List<EpisodeNumber> aired =
        IntStream.rangeClosed(1, 50).mapToObj(episode -> number(1, episode)).toList();

    Map<EpisodeNumber, EpisodeNumber> auto = EpisodeGroupNumbering.autoNumbers(aired, grouped);

    assertThat(auto.get(number(1, 48))).isEqualTo(number(4, 12));
    assertThat(auto.get(number(1, 49))).isEqualTo(number(4, 13));
    assertThat(auto.get(number(1, 50))).isEqualTo(number(4, 14));
    assertThat(auto).doesNotContainKey(number(1, 99));

    EpisodeGroup lateStart = group("l", new int[] {1, 1, 3, 10});
    Map<EpisodeNumber, EpisodeNumber> early =
        EpisodeGroupNumbering.autoNumbers(
            List.of(number(1, 2), number(1, 1), number(1, 3)),
            EpisodeGroupNumbering.evaluate(lateStart).numbers());
    assertThat(early.get(number(1, 1))).as("앞 회차가 없으면 TMDB 번호").isEqualTo(number(1, 1));
    assertThat(early.get(number(1, 2))).as("그다음은 앞 회차의 다음 화").isEqualTo(number(1, 2));
    assertThat(early.get(number(1, 3))).isEqualTo(number(1, 1));
  }

  @Test
  @DisplayName("그룹이 없으면 자동 번호는 TMDB 번호다")
  void usesTmdbNumbersWithoutGroup() {
    assertThat(EpisodeGroupNumbering.autoNumbers(List.of(number(2, 3), number(1, 7)), null))
        .containsExactly(
            Map.entry(number(1, 7), number(1, 7)), Map.entry(number(2, 3), number(2, 3)));
  }

  private static EpisodeNumber number(int season, int episode) {
    return new EpisodeNumber(season, episode);
  }

  private static GroupEpisode episode(int season, int episode, int order) {
    return new GroupEpisode(season, episode, order, TmdbGroupFixtures.FRIEREN_TMDB);
  }
}
