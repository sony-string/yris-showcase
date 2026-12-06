package com.yris.admin.cowatch.service;

import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 같이보기 번호 공통 규칙 — 겹침 검사와 통산 번호 다시 매기기(SPEC §5.2 5항·§5.6 5·8항, SD-38).
 *
 * <p>겹침은 <strong>쓰기 전에</strong> 지우지 않은 회차 전부의 최종 번호로 한 번에 본다(LD-18). 그래서 (시즌, 화) 유일 제약은 미뤄 둔 채 커밋까지
 * 가고, 그 제약에 걸리면 쓰기 순서 버그다(500).
 */
final class EpisodeNumbering {

  /** 같이보기 (시즌, 화) 순 — 통산 번호의 순서다(SD-23). */
  static final Comparator<CowatchEpisode> DISPLAY_ORDER =
      Comparator.comparingInt(CowatchEpisode::getSeasonNumber)
          .thenComparingInt(CowatchEpisode::getEpisodeNumber);

  private EpisodeNumbering() {}

  /**
   * 겹침 검사의 한 줄 — 지우지 않은 회차 하나와 쓰기 뒤 그 회차의 같이보기 번호.
   *
   * @param cowatchEpisodeId 새로 들어올 회차면 null
   * @param tmdb TMDB 원래 번호, 직접 추가한 회차면 null
   * @param current 지금 같이보기 번호, 새로 들어올 회차면 null
   * @param target 쓰기 뒤 같이보기 번호
   */
  record Candidate(
      Long cowatchEpisodeId, EpisodeNumber tmdb, EpisodeNumber current, EpisodeNumber target) {

    static Candidate of(CowatchEpisode row, EpisodeNumber target) {
      return new Candidate(row.getId(), tmdbOf(row), displayOf(row), target);
    }

    /** 그 번호를 지금 가진 회차인가 — {@code conflicts}에서 받을 회차보다 앞에 둔다. */
    boolean holds() {
      return target.equals(current);
    }
  }

  /** 겹친 번호 하나와 그 번호를 갖거나 받을 회차. */
  record Conflict(EpisodeNumber number, List<Candidate> episodes) {}

  /** 그 번호를 가진 지금 회차 먼저, 다음이 받을 회차. 같은 쪽은 회차 ID 순, 새 회차(ID null)가 끝, 그다음 TMDB 번호 순. */
  private static final Comparator<Candidate> CONFLICT_ORDER =
      Comparator.comparing((Candidate candidate) -> candidate.holds() ? 0 : 1)
          .thenComparing(
              Candidate::cowatchEpisodeId, Comparator.nullsLast(Comparator.naturalOrder()))
          .thenComparing(Candidate::tmdb, Comparator.nullsLast(Comparator.naturalOrder()));

  /** 쓰기 뒤 번호가 둘 이상 같은 곳 전부 — (시즌, 화) 순(§3.5 {@code conflicts}). */
  static List<Conflict> conflicts(List<Candidate> candidates) {
    Map<EpisodeNumber, List<Candidate>> byTarget = new TreeMap<>();
    for (Candidate candidate : candidates) {
      byTarget.computeIfAbsent(candidate.target(), key -> new ArrayList<>()).add(candidate);
    }
    List<Conflict> conflicts = new ArrayList<>();
    byTarget.forEach(
        (number, sharing) -> {
          if (sharing.size() > 1) {
            conflicts.add(new Conflict(number, sharing.stream().sorted(CONFLICT_ORDER).toList()));
          }
        });
    return conflicts;
  }

  /** ProblemDetail 확장 필드 {@code conflicts}의 값(ARCH §5.1 예시). */
  static List<Map<String, Object>> toProblemProperty(List<Conflict> conflicts) {
    List<Map<String, Object>> rows = new ArrayList<>();
    for (Conflict conflict : conflicts) {
      List<Map<String, Object>> episodes = new ArrayList<>();
      for (Candidate candidate : conflict.episodes()) {
        Map<String, Object> episode = new LinkedHashMap<>();
        episode.put("cowatchEpisodeId", candidate.cowatchEpisodeId());
        episode.put(
            "tmdbSeasonNumber", candidate.tmdb() == null ? null : candidate.tmdb().season());
        episode.put(
            "tmdbEpisodeNumber", candidate.tmdb() == null ? null : candidate.tmdb().episode());
        episodes.add(episode);
      }
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("seasonNumber", conflict.number().season());
      row.put("episodeNumber", conflict.number().episode());
      row.put("episodes", episodes);
      rows.add(row);
    }
    return rows;
  }

  /**
   * 지우지 않은 행 전부를 같이보기 (시즌, 화) 순으로 통산 1부터 다시 매긴다(§5.2 5항). 호출부가 통산 유일 제약을 커밋까지 미뤄 둔다.
   *
   * @return 통산 번호가 바뀐 행 수
   */
  static int renumberCumulative(List<CowatchEpisode> rows, Instant now) {
    List<CowatchEpisode> ordered = new ArrayList<>(rows);
    ordered.sort(DISPLAY_ORDER);
    int changed = 0;
    for (int index = 0; index < ordered.size(); index++) {
      CowatchEpisode row = ordered.get(index);
      if (row.getCumulativeNumber() != index + 1) {
        row.renumber(index + 1);
        row.touch(now);
        changed++;
      }
    }
    return changed;
  }

  static EpisodeNumber displayOf(CowatchEpisode row) {
    return new EpisodeNumber(row.getSeasonNumber(), row.getEpisodeNumber());
  }

  /** TMDB 원래 번호 — 직접 추가한 회차는 null. */
  static EpisodeNumber tmdbOf(CowatchEpisode row) {
    return row.isManuallyAdded()
        ? null
        : new EpisodeNumber(row.getTmdbSeasonNumber(), row.getTmdbEpisodeNumber());
  }

  /** 자동 번호 — 직접 추가한 회차는 null. */
  static EpisodeNumber autoOf(CowatchEpisode row) {
    return row.getAutoSeasonNumber() == null
        ? null
        : new EpisodeNumber(row.getAutoSeasonNumber(), row.getAutoEpisodeNumber());
  }

  static boolean sameNumber(CowatchEpisode row, EpisodeNumber number) {
    return Objects.equals(displayOf(row), number);
  }
}
