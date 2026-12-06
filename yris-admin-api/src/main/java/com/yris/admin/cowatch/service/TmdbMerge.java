package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.service.TmdbTvClient.Show;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.NumberSource;
import com.yris.admin.crossdb.cowatch.entity.RuntimeSource;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * TMDB 병합 — 작품 추가·다시 받기·미리보기 공용(SPEC §5.2).
 *
 * <p>TMDB 원래 번호가 대조 키다(LD-16). 있는 행은 TMDB 칸과 자동 번호만 새 값으로 쓰고 손으로 넣은 번호·러닝타임({@code MANUAL})·링크·연결은
 * 건드리지 않는다(FR-5·SC-3). 목록에서 빠진 행은 지우지 않고 「TMDB에서 빠짐」으로 둔다(SD-12). 새 회차는 방영(한국 날짜 오늘 이전·당일)일 때만
 * 넣는다(SD-20). 같이보기 번호가 겹치면 아무것도 바꾸지 않는다(SD-38). 마지막에 지우지 않은 행 전부를 같이보기 (시즌, 화) 순으로 통산 1부터 다시 매긴다 —
 * 호출부가 두 번호 유일 제약을 커밋까지 미뤄 둔다.
 */
final class TmdbMerge {

  /** 방영 판정의 날짜 축(SD-20). */
  static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

  /** 저장 러닝타임 = (TMDB 분 + 2) × 60초(SD-4). */
  static final int RUNTIME_BUFFER_MIN = 2;

  private TmdbMerge() {}

  static LocalDate koreanToday(Clock clock) {
    return LocalDate.ofInstant(clock.instant(), KOREA);
  }

  /** 방영일이 한국 날짜 오늘이거나 그 전이면 방영이다. 없으면 방영 전이다(SD-20). */
  static boolean aired(LocalDate airDate, LocalDate today) {
    return airDate != null && !airDate.isAfter(today);
  }

  /** 분이 없거나 0 이하면 저장 러닝타임도 없다(케이스 28). */
  static Integer storedRuntimeSec(Integer runtimeMin) {
    if (runtimeMin == null || runtimeMin <= 0) {
      return null;
    }
    return (runtimeMin + RUNTIME_BUFFER_MIN) * 60;
  }

  /**
   * 작품명 한 언어 — 그 언어 이름이 원어 이름과 같은데 원어가 그 언어가 아니면 번역이 없는 것이다(§5.2 6항, 케이스 29). 단 영어는 원어 이름의 글자가 모두
   * 라틴 문자면 그 이름이 곧 영어 이름이라 둔다(SD-39, 케이스 29b — {@code SAKAMOTO DAYS}).
   *
   * @param language ISO 639-1 — {@code ko}·{@code en}
   */
  static String localizedTitle(
      String name, String originalName, String originalLanguage, String language) {
    String value = blankToNull(name);
    if (value == null) {
      return null;
    }
    if (value.equals(originalName)
        && !language.equals(originalLanguage)
        && !(language.equals("en") && latinLettersOnly(originalName))) {
      return null;
    }
    return value;
  }

  /** 글자가 모두 라틴 문자면 참이다. 숫자·기호·공백은 글자로 세지 않는다(SD-39). */
  static boolean latinLettersOnly(String text) {
    return text.codePoints()
        .filter(Character::isLetter)
        .allMatch(
            codePoint -> Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN);
  }

  static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }

  /** 미리보기 한 줄 — 저장 전 회차 표(§3.5). */
  record PreviewRow(
      int cumulativeNumber,
      int seasonNumber,
      int episodeNumber,
      String titleKo,
      String titleEn,
      LocalDate airDate,
      Integer tmdbRuntimeMin,
      Integer runtimeSec) {}

  record Preview(List<PreviewRow> rows, int upcomingSkipped, int specialsSkipped) {}

  /** 빈 작품에 병합했을 때의 회차 — 쓰지 않는다. */
  static Preview preview(Show show, LocalDate today) {
    List<PreviewRow> rows = new ArrayList<>();
    int upcoming = 0;
    for (ShowEpisode episode : show.episodes()) {
      if (!aired(episode.airDate(), today)) {
        upcoming++;
        continue;
      }
      rows.add(
          new PreviewRow(
              rows.size() + 1,
              episode.seasonNumber(),
              episode.episodeNumber(),
              blankToNull(episode.titleKo()),
              blankToNull(episode.titleEn()),
              episode.airDate(),
              episode.runtimeMin(),
              storedRuntimeSec(episode.runtimeMin())));
    }
    return new Preview(List.copyOf(rows), upcoming, show.specialsCount());
  }

  /** 다시 받기 요약 — 번호는 다시 매긴 통산 번호다(§3.5). */
  record Summary(List<Integer> added, List<Integer> tmdbMissing, List<Integer> returned) {}

  /**
   * @param created 새로 넣을 행(아직 저장 전)
   * @param upcomingSkipped 이번에 뺀 방영 전 회차 수
   * @param renumbered 같이보기 번호가 바뀐 있는 행 수(이력 {@code renumbered})
   * @param conflicts 같이보기 번호가 겹치는 곳. 비어 있지 않으면 아무 행도 바꾸지 않았다(SD-38)
   */
  record Result(
      List<CowatchEpisode> created,
      Summary summary,
      int upcomingSkipped,
      int renumbered,
      List<EpisodeNumbering.Conflict> conflicts) {

    boolean blocked() {
      return !conflicts.isEmpty();
    }
  }

  /** 그룹 없이 합친다 — 자동 번호는 TMDB 번호다(작품 추가·영화·테스트). */
  static Result merge(
      long cowatchTitleId, List<CowatchEpisode> existing, Show show, LocalDate today, Instant now) {
    return merge(cowatchTitleId, existing, show, null, today, now);
  }

  /**
   * 있는 행 위에 TMDB 목록을 합친다(§5.2). 있는 행은 제자리에서 바뀌고 새 행은 {@link Result#created()}로 나온다.
   *
   * <p>대조 키는 TMDB 원래 번호다 — 같이보기 번호를 어드민이 고치거나 그룹이 다시 매겨도 같은 행을 찾는다. 직접 추가한 회차는 대조하지 않는다(SD-37). 모든
   * 행의 같이보기 번호를 먼저 계산해 겹치면 아무것도 바꾸지 않고 {@link Result#conflicts()}로 돌려준다(SD-38) — 호출부가 409로 낸다.
   *
   * @param existing 그 작품의 지우지 않은 행 전부(잠금 뒤 다시 읽은 것, 직접 추가 포함)
   * @param grouped 고른 그룹이 매긴 번호(TMDB 원래 번호 → 그룹 번호). 그룹이 없으면 null
   */
  static Result merge(
      long cowatchTitleId,
      List<CowatchEpisode> existing,
      Show show,
      Map<EpisodeNumber, EpisodeNumber> grouped,
      LocalDate today,
      Instant now) {
    Map<EpisodeNumber, ShowEpisode> fetched = new LinkedHashMap<>();
    for (ShowEpisode episode : show.episodes()) {
      fetched.putIfAbsent(
          new EpisodeNumber(episode.seasonNumber(), episode.episodeNumber()), episode);
    }
    Map<EpisodeNumber, EpisodeNumber> auto =
        EpisodeGroupNumbering.autoNumbers(List.copyOf(fetched.keySet()), grouped);

    // 1) 계산 — 아직 아무 행도 바꾸지 않는다.
    Map<EpisodeNumber, CowatchEpisode> byTmdb = new LinkedHashMap<>();
    List<EpisodeNumbering.Candidate> candidates = new ArrayList<>();
    for (CowatchEpisode row : existing) {
      EpisodeNumber tmdb = EpisodeNumbering.tmdbOf(row);
      EpisodeNumber target = EpisodeNumbering.displayOf(row);
      if (tmdb != null) {
        byTmdb.put(tmdb, row);
        if (fetched.containsKey(tmdb) && row.getNumberSource() == NumberSource.TMDB) {
          target = auto.get(tmdb);
        }
      }
      candidates.add(EpisodeNumbering.Candidate.of(row, target));
    }
    List<ShowEpisode> toCreate = new ArrayList<>();
    int upcoming = 0;
    for (Map.Entry<EpisodeNumber, ShowEpisode> entry : fetched.entrySet()) {
      if (byTmdb.containsKey(entry.getKey())) {
        continue;
      }
      if (!aired(entry.getValue().airDate(), today)) {
        upcoming++;
        continue;
      }
      toCreate.add(entry.getValue());
      candidates.add(
          new EpisodeNumbering.Candidate(null, entry.getKey(), null, auto.get(entry.getKey())));
    }
    List<EpisodeNumbering.Conflict> conflicts = EpisodeNumbering.conflicts(candidates);
    if (!conflicts.isEmpty()) {
      return new Result(
          List.of(), new Summary(List.of(), List.of(), List.of()), upcoming, 0, conflicts);
    }

    // 2) 적용.
    List<CowatchEpisode> missing = new ArrayList<>();
    List<CowatchEpisode> returned = new ArrayList<>();
    int renumbered = 0;
    for (Map.Entry<EpisodeNumber, CowatchEpisode> entry : byTmdb.entrySet()) {
      CowatchEpisode row = entry.getValue();
      ShowEpisode source = fetched.get(entry.getKey());
      if (source == null) {
        if (!row.isTmdbMissing()) {
          row.markTmdbMissing(true);
          row.touch(now);
          missing.add(row);
        }
        continue;
      }
      EpisodeNumber before = EpisodeNumbering.displayOf(row);
      EpisodeNumber number = auto.get(entry.getKey());
      boolean changed = refresh(row, source);
      changed |= row.changeAutoNumber(number.season(), number.episode());
      if (!before.equals(EpisodeNumbering.displayOf(row))) {
        renumbered++;
      }
      if (row.isTmdbMissing()) {
        row.markTmdbMissing(false);
        returned.add(row);
        changed = true;
      }
      if (changed) {
        row.touch(now);
      }
    }

    List<CowatchEpisode> created = new ArrayList<>();
    for (ShowEpisode episode : toCreate) {
      EpisodeNumber tmdb = new EpisodeNumber(episode.seasonNumber(), episode.episodeNumber());
      EpisodeNumber number = auto.get(tmdb);
      CowatchEpisode row =
          CowatchEpisode.fromTmdb(
              cowatchTitleId,
              tmdb.season(),
              tmdb.episode(),
              number.season(),
              number.episode(),
              0,
              now);
      refresh(row, episode);
      created.add(row);
    }

    List<CowatchEpisode> all = new ArrayList<>(existing);
    all.addAll(created);
    EpisodeNumbering.renumberCumulative(all, now);

    return new Result(
        List.copyOf(created),
        new Summary(numbers(created), numbers(missing), numbers(returned)),
        upcoming,
        renumbered,
        List.of());
  }

  /** TMDB 칸 넷과 (MANUAL이 아니면) 러닝타임을 새 값으로. 바뀐 게 있으면 참. */
  private static boolean refresh(CowatchEpisode row, ShowEpisode source) {
    String titleKo = blankToNull(source.titleKo());
    String titleEn = blankToNull(source.titleEn());
    boolean changed =
        !Objects.equals(row.getTitleKo(), titleKo)
            || !Objects.equals(row.getTitleEn(), titleEn)
            || !Objects.equals(row.getAirDate(), source.airDate())
            || !Objects.equals(row.getTmdbRuntimeMin(), source.runtimeMin());
    row.refreshTmdb(titleKo, titleEn, source.airDate(), source.runtimeMin());
    if (row.getRuntimeSource() != RuntimeSource.MANUAL) {
      Integer runtimeSec = storedRuntimeSec(source.runtimeMin());
      RuntimeSource runtimeSource = runtimeSec == null ? null : RuntimeSource.TMDB;
      if (!Objects.equals(row.getRuntimeSec(), runtimeSec)
          || row.getRuntimeSource() != runtimeSource) {
        row.changeRuntime(runtimeSec, runtimeSource);
        changed = true;
      }
    }
    return changed;
  }

  private static List<Integer> numbers(List<CowatchEpisode> rows) {
    return rows.stream().map(CowatchEpisode::getCumulativeNumber).sorted().toList();
  }

  private static String key(int seasonNumber, int episodeNumber) {
    return seasonNumber + ":" + episodeNumber;
  }
}
