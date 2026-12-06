package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.EpisodeLink;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.room.EpisodeRef;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 회차 계산(SPEC §5.4) — 순수 함수다. 작품 조회 결과·지금 회차·범위 끝으로 다음 회차와 건너뛴 링크 없는 회차를 정한다.
 *
 * <p>회차 줄은 시즌 번호 순, 그 안을 화 번호 순으로 편 목록이다. 지금 회차를 ID로 찾고, 못 찾으면 지금 (시즌, 화) 바로 뒤부터 본다. 지금 번호가 없거나 범위
 * 끝 ID가 줄에 없으면 종료(건너뛴 것 없음)다. 지금 다음부터 범위 끝까지 링크 없는 회차는 건너뛰고 첫 링크 있는 회차가 다음이다. 없으면 종료이고 그 사이 범위 회차가
 * 전부 건너뛴 회차다. 작품 조회가 빈 값이면 종료다.
 *
 * <p>종료로 끝날 때 낸 완료 회차에 범위 끝 회차가 없으면 범위 끝 회차 완료를 마지막에 하나 더 낸다 — 방 도메인이 범위 끝 회차 완료로 방을 닫기 때문이다(계약
 * 6-3). 그 회차는 작품 조회에 있으면 (ID, 시즌, 화), 없으면 ID만이다.
 *
 * <p>「링크 있음」·영상·길이는 방 OTT 기준이다(SPEC-FDH-409-cowatch-api §3.8) — 다음 화·건너뜀·종료 회차를 방 OTT 링크로 정하고, 길이는
 * 방 OTT 링크 길이(링크 길이가 비면 회차 길이)를 쓴다.
 */
final class EpisodeSequence {

  private EpisodeSequence() {}

  /**
   * 회차 하나 — 작품 조회에서 읽은 값.
   *
   * @param ref 회차 참조(번호를 모르면 null)
   * @param videoId 방 OTT 링크가 있으면 그 영상 코드, 없으면 null
   * @param runtimeMs 러닝타임 — 방 OTT 링크가 있으면 {@code links[].runtimeSec}, 없으면 회차 {@code runtimeSec}, ×
   *     1000. 없거나 0 이하면 null
   */
  record Entry(EpisodeRef ref, String videoId, Long runtimeMs) {

    boolean linked() {
      return videoId != null;
    }
  }

  /** 회차 끝의 결과. */
  sealed interface Step permits Next, Last {

    /** 지금 회차 다음부터 차례로 건너뛴 링크 없는 회차. */
    List<EpisodeRef> skipped();
  }

  /**
   * 다음 회차로 넘어간다.
   *
   * @param episode 다음 회차
   * @param finalEpisode 다음 회차가 종료 회차인지
   * @param skipped 건너뛴 회차
   */
  record Next(Entry episode, boolean finalEpisode, List<EpisodeRef> skipped) implements Step {

    Next {
      skipped = List.copyOf(skipped);
    }
  }

  /**
   * 지금 회차가 마지막이다 — 완료.
   *
   * @param skipped 범위 끝까지 건너뛴 회차
   * @param rangeEnd 범위 끝 회차 — 작품 조회에 없으면 번호 없이 ID만
   */
  record Last(List<EpisodeRef> skipped, EpisodeRef rangeEnd) implements Step {

    Last {
      skipped = List.copyOf(skipped);
    }
  }

  /** 지금 회차 다음 — 방 OTT 링크가 있는 회차로. */
  static Step after(
      Optional<SupportedTitle> title,
      OttProvider provider,
      EpisodeRef current,
      long endCowatchEpisodeId) {
    EpisodeRef rangeEnd = entry(title, provider, endCowatchEpisodeId).ref();
    if (title.isEmpty()) {
      return new Last(List.of(), rangeEnd);
    }
    List<Line> line = line(title.get(), provider);
    int end = indexOf(line, endCowatchEpisodeId);
    if (end < 0) {
      return new Last(List.of(), rangeEnd);
    }
    int start = startAfter(line, current);
    if (start < 0) {
      return new Last(List.of(), rangeEnd);
    }
    List<EpisodeRef> skipped = new ArrayList<>();
    for (int i = start; i <= end; i++) {
      Line candidate = line.get(i);
      if (candidate.entry().linked()) {
        return new Next(candidate.entry(), !anyLinked(line, i + 1, end), skipped);
      }
      skipped.add(candidate.entry().ref());
    }
    return new Last(skipped, rangeEnd);
  }

  /**
   * 회차 끝에 낼 완료 회차 — 끝난 회차 → 건너뛴 회차 차례 → 종료인데 범위 끝 회차가 아직 없으면 범위 끝 회차(SPEC §5.4).
   *
   * @param current 끝난 회차
   */
  static List<EpisodeRef> completed(EpisodeRef current, Step step) {
    List<EpisodeRef> completed = new ArrayList<>();
    completed.add(current);
    completed.addAll(step.skipped());
    if (step instanceof Last last
        && completed.stream()
            .noneMatch(e -> e.cowatchEpisodeId() == last.rangeEnd().cowatchEpisodeId())) {
      completed.add(last.rangeEnd());
    }
    return completed;
  }

  /**
   * 종료 회차 완료에 낼 완료 회차(SPEC §5.4) — 끝난 회차 → 건너뛴 회차 차례 → 여기까지 범위 끝 회차가 없으면 범위 끝 회차. 범위 끝 회차는 작품 조회에
   * 있으면 (ID, 시즌, 화), 없으면 ID만이다. 작품 조회가 빈 값이면 끝난 회차 뒤 범위 끝 회차 하나다.
   *
   * @param current 끝난 회차
   */
  static List<EpisodeRef> completion(
      Optional<SupportedTitle> title,
      OttProvider provider,
      EpisodeRef current,
      long endCowatchEpisodeId) {
    List<EpisodeRef> completed = new ArrayList<>();
    completed.add(current);
    completed.addAll(after(title, provider, current, endCowatchEpisodeId).skipped());
    if (completed.stream().noneMatch(e -> e.cowatchEpisodeId() == endCowatchEpisodeId)) {
      completed.add(entry(title, provider, endCowatchEpisodeId).ref());
    }
    return completed;
  }

  /** 그 회차가 종료 회차인지 — 같은 계산이 종료로 끝나는지. */
  static boolean isFinal(
      Optional<SupportedTitle> title,
      OttProvider provider,
      EpisodeRef episode,
      long endCowatchEpisodeId) {
    return after(title, provider, episode, endCowatchEpisodeId) instanceof Last;
  }

  /** 회차 하나 — 작품에서 못 찾으면 번호·링크·러닝타임 없이 ID만 남긴다. 영상·길이는 방 OTT 링크 기준이다. */
  static Entry entry(Optional<SupportedTitle> title, OttProvider provider, long cowatchEpisodeId) {
    return title
        .flatMap(
            t ->
                line(t, provider).stream()
                    .filter(l -> l.entry().ref().cowatchEpisodeId() == cowatchEpisodeId)
                    .findFirst())
        .map(Line::entry)
        .orElseGet(() -> new Entry(new EpisodeRef(cowatchEpisodeId, null, null), null, null));
  }

  private record Line(int season, int number, Entry entry) {}

  private static List<Line> line(SupportedTitle title, OttProvider provider) {
    List<Line> line = new ArrayList<>();
    title.seasons().stream()
        .sorted(Comparator.comparingInt(Season::number))
        .forEach(
            season ->
                season.episodes().stream()
                    .sorted(Comparator.comparingInt(Episode::number))
                    .forEach(
                        episode ->
                            line.add(
                                new Line(
                                    season.number(),
                                    episode.number(),
                                    of(season, episode, provider)))));
    return line;
  }

  private static Entry of(Season season, Episode episode, OttProvider provider) {
    Optional<EpisodeLink> link = episode.link(provider);
    Integer runtimeSec = link.isPresent() ? link.get().runtimeSec() : episode.runtimeSec();
    return new Entry(
        new EpisodeRef(episode.cowatchEpisodeId(), season.number(), episode.number()),
        link.map(EpisodeLink::videoId).orElse(null),
        runtimeSec == null || runtimeSec <= 0 ? null : runtimeSec * 1000L);
  }

  private static boolean anyLinked(List<Line> line, int from, int to) {
    for (int i = from; i <= to; i++) {
      if (line.get(i).entry().linked()) {
        return true;
      }
    }
    return false;
  }

  private static int indexOf(List<Line> line, long cowatchEpisodeId) {
    for (int i = 0; i < line.size(); i++) {
      if (line.get(i).entry().ref().cowatchEpisodeId() == cowatchEpisodeId) {
        return i;
      }
    }
    return -1;
  }

  /** 지금 회차 다음 위치 — 못 찾으면 (시즌, 화) 바로 뒤. 번호가 없으면 -1. */
  private static int startAfter(List<Line> line, EpisodeRef current) {
    int at = indexOf(line, current.cowatchEpisodeId());
    if (at >= 0) {
      return at + 1;
    }
    if (current.season() == null || current.episode() == null) {
      return -1;
    }
    for (int i = 0; i < line.size(); i++) {
      Line candidate = line.get(i);
      int bySeason = Integer.compare(candidate.season(), current.season());
      if (bySeason > 0 || (bySeason == 0 && candidate.number() > current.episode())) {
        return i;
      }
    }
    return line.size();
  }
}
