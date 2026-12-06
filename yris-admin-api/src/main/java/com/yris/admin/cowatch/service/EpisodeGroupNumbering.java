package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.service.TmdbTvClient.EpisodeGroup;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupEpisode;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupPart;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * TMDB 에피소드 그룹으로 같이보기 시즌·화를 매기는 규칙(SPEC §5.6 1~3항, ARCH LD-18, SD-35).
 *
 * <p>그룹은 TMDB 회원이 회차를 시즌과 다르게 묶어 올린 목록이다. 회차가 전부 특별편(시즌 0)인 묶음은 빼고, 남은 본편 묶음을 {@code order} 순으로 놓은
 * 순위가 시즌, 묶음 안 회차를 {@code order} 순으로 놓은 순위가 화다. {@code order} 값을 그대로 쓰지 않는 것은 0부터 시작하고 빈 번호가 생기기
 * 때문이다. 순위는 그룹 응답만으로 정한다 — 그룹에만 있는 회차도 자리를 차지하므로 TMDB 시즌 목록이 바뀌어도 그룹이 매긴 번호는 그대로다.
 *
 * <p>그룹에 없는 본편 회차는 TMDB 순서로 바로 앞 회차 자동 번호의 다음 화다(그룹 3시즌 12화 다음 회차는 3시즌 13화). 앞 회차가 없으면 TMDB 번호다.
 */
final class EpisodeGroupNumbering {

  /** 쓸 수 없는 그룹의 사유 — 확장 필드 {@code reason}·{@code unusableReason} 값이다(ARCH §5.1). */
  enum Unusable {
    MIXED_SPECIALS,
    DUPLICATE_EPISODE,
    NO_MAIN_EPISODES
  }

  /** 매길 시즌 하나와 그 회차 수(방영 전·그룹에만 있는 회차 포함, #28 {@code seasons}). */
  record SeasonCount(int seasonNumber, int episodeCount) {}

  /**
   * 그룹 하나의 판정.
   *
   * @param unusable 쓸 수 없으면 그 사유, 쓸 수 있으면 null
   * @param numbers TMDB 원래 번호 → 그룹이 매긴 번호. 쓸 수 없으면 비어 있다
   * @param seasons 매길 시즌별 회차 수. 쓸 수 없으면 비어 있다
   * @param listed 그룹 어느 묶음에든 있는 TMDB 번호(특별편 포함) — #28 {@code ungroupedCount}의 재료
   */
  record Evaluation(
      Unusable unusable,
      Map<EpisodeNumber, EpisodeNumber> numbers,
      List<SeasonCount> seasons,
      Set<EpisodeNumber> listed) {

    boolean usable() {
      return unusable == null;
    }
  }

  private EpisodeGroupNumbering() {}

  /**
   * 그룹을 판정하고 번호를 매긴다 — 판정은 섞임 → 중복 → 본편 없음 순이다(§5.6 1항).
   *
   * <p>묶음 순서가 같으면 TMDB가 준 순서, 묶음 안 회차 순서가 같으면 TMDB 시즌·화 순이다.
   */
  static Evaluation evaluate(EpisodeGroup group) {
    Set<EpisodeNumber> listed = new HashSet<>();
    group.parts().forEach(part -> part.episodes().forEach(e -> listed.add(numberOf(e))));

    List<GroupPart> main = new ArrayList<>();
    boolean mixed = false;
    for (GroupPart part : group.parts()) {
      if (part.episodes().isEmpty()) {
        continue;
      }
      boolean hasSpecial = part.episodes().stream().anyMatch(e -> e.seasonNumber() == 0);
      boolean hasMain = part.episodes().stream().anyMatch(e -> e.seasonNumber() > 0);
      if (hasSpecial && hasMain) {
        mixed = true;
      } else if (hasMain) {
        main.add(part);
      }
    }
    if (mixed) {
      return unusable(Unusable.MIXED_SPECIALS, listed);
    }
    Set<EpisodeNumber> seen = new HashSet<>();
    for (GroupPart part : main) {
      for (GroupEpisode episode : part.episodes()) {
        if (!seen.add(numberOf(episode))) {
          return unusable(Unusable.DUPLICATE_EPISODE, listed);
        }
      }
    }
    if (main.isEmpty()) {
      return unusable(Unusable.NO_MAIN_EPISODES, listed);
    }

    // 안정 정렬이라 order가 같으면 TMDB가 준 순서가 남는다.
    List<GroupPart> ordered = new ArrayList<>(main);
    ordered.sort(Comparator.comparingInt(GroupPart::order));
    Map<EpisodeNumber, EpisodeNumber> numbers = new LinkedHashMap<>();
    List<SeasonCount> seasons = new ArrayList<>();
    for (int seasonIndex = 0; seasonIndex < ordered.size(); seasonIndex++) {
      List<GroupEpisode> episodes = new ArrayList<>(ordered.get(seasonIndex).episodes());
      episodes.sort(
          Comparator.comparingInt(GroupEpisode::order)
              .thenComparing(EpisodeGroupNumbering::numberOf));
      for (int episodeIndex = 0; episodeIndex < episodes.size(); episodeIndex++) {
        numbers.put(
            numberOf(episodes.get(episodeIndex)),
            new EpisodeNumber(seasonIndex + 1, episodeIndex + 1));
      }
      seasons.add(new SeasonCount(seasonIndex + 1, episodes.size()));
    }
    return new Evaluation(null, Map.copyOf(numbers), List.copyOf(seasons), Set.copyOf(listed));
  }

  /**
   * 받은 TMDB 회차 전부의 자동 번호(§5.6 3항).
   *
   * @param tmdbOrder 받은 회차의 TMDB 원래 번호 — 시즌 0을 뺀 것, 순서는 상관없다(여기서 TMDB 순서로 놓는다)
   * @param grouped 그룹이 매긴 번호. 그룹이 없으면 null — 자동 번호는 TMDB 번호다
   * @return TMDB 원래 번호 → 자동 번호
   */
  static Map<EpisodeNumber, EpisodeNumber> autoNumbers(
      List<EpisodeNumber> tmdbOrder, Map<EpisodeNumber, EpisodeNumber> grouped) {
    List<EpisodeNumber> ordered = tmdbOrder.stream().distinct().sorted().toList();
    Map<EpisodeNumber, EpisodeNumber> auto = new LinkedHashMap<>();
    EpisodeNumber previous = null;
    for (EpisodeNumber tmdb : ordered) {
      EpisodeNumber number;
      if (grouped == null) {
        number = tmdb;
      } else if (grouped.containsKey(tmdb)) {
        number = grouped.get(tmdb);
      } else {
        number = previous == null ? tmdb : previous.next();
      }
      auto.put(tmdb, number);
      previous = number;
    }
    return auto;
  }

  private static Evaluation unusable(Unusable reason, Set<EpisodeNumber> listed) {
    return new Evaluation(reason, Map.of(), List.of(), Set.copyOf(listed));
  }

  private static EpisodeNumber numberOf(GroupEpisode episode) {
    return new EpisodeNumber(episode.seasonNumber(), episode.episodeNumber());
  }
}
