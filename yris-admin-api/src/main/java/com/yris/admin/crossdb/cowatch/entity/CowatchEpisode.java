package com.yris.admin.crossdb.cowatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_cowatch.cowatch_episode} — TMDB 방영 회차나 어드민이 직접 추가한 회차 한 행(SD-19·SD-20·SD-37).
 *
 * <p><strong>링크 칸 넷은 메서드 셋으로만 바꾼다</strong> — {@link #link}·{@link #markGone}·{@link #clearLink}.
 * DB의 {@code cowatch_episode_link_state_check}가 허락하는 세 모양(빈 칸·링크·사라짐)을 코드도 그대로 지키게 하려는 것이다. 칸을 하나씩
 * 고치면 중간 모양이 flush에 실려 CHECK 위반으로 끝난다.
 *
 * <p>러닝타임 값과 출처도 짝으로만 바꾼다({@code cowatch_episode_runtime_pair_check}).
 *
 * <p><strong>번호 칸은 세 벌이다</strong>(LD-16). {@code season_number}·{@code episode_number}는 같이보기가 읽는
 * 번호, {@code tmdb_*}는 다시 받기의 대조 키(넣은 뒤 안 바꿈), {@code auto_*}는 자동 번호(그룹이 매긴 번호, 그룹이 없으면 TMDB 번호)다.
 * 행은 팩토리 둘({@link #fromTmdb}·{@link #manuallyAdded})로만 만든다 — DB의 {@code
 * cowatch_episode_number_origin_check}가 허락하는 두 모양이다. 번호는 메서드 셋({@link #changeAutoNumber}·{@link
 * #changeNumber}·{@link #revertNumber})으로만 바꾼다.
 */
@Entity
@Table(name = "cowatch_episode")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CowatchEpisode {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "cowatch_title_id", nullable = false, updatable = false)
  private long cowatchTitleId;

  /** 같이보기 시즌·화 — 같이보기 조회가 읽는 번호다. 출처가 {@code TMDB}면 자동 번호와 같다(SD-35·SD-36). */
  @Column(name = "season_number", nullable = false)
  private int seasonNumber;

  @Column(name = "episode_number", nullable = false)
  private int episodeNumber;

  /** TMDB 원래 시즌·화 — 다시 받기의 대조 키라 넣은 뒤 바꾸지 않는다(§5.2 1항). 직접 추가한 회차는 null이다. */
  @Column(name = "tmdb_season_number", updatable = false)
  private Integer tmdbSeasonNumber;

  @Column(name = "tmdb_episode_number", updatable = false)
  private Integer tmdbEpisodeNumber;

  /** 자동 번호 — 되돌리기의 값(LD-18). 직접 추가한 회차는 null이다. */
  @Column(name = "auto_season_number")
  private Integer autoSeasonNumber;

  @Column(name = "auto_episode_number")
  private Integer autoEpisodeNumber;

  @Enumerated(EnumType.STRING)
  @Column(name = "number_source", nullable = false)
  private NumberSource numberSource;

  @Column(name = "cumulative_number", nullable = false)
  private int cumulativeNumber;

  @Column(name = "title_ko")
  private String titleKo;

  @Column(name = "title_en")
  private String titleEn;

  @Column(name = "air_date")
  private LocalDate airDate;

  @Column(name = "tmdb_runtime_min")
  private Integer tmdbRuntimeMin;

  @Column(name = "runtime_sec")
  private Integer runtimeSec;

  @Enumerated(EnumType.STRING)
  @Column(name = "runtime_source")
  private RuntimeSource runtimeSource;

  @Column(name = "netflix_video_id")
  private Long netflixVideoId;

  @Column(name = "netflix_title_ref")
  private Long netflixTitleRef;

  @Enumerated(EnumType.STRING)
  @Column(name = "link_source")
  private LinkSource linkSource;

  @Column(name = "gone_video_id")
  private Long goneVideoId;

  @Column(name = "tmdb_missing", nullable = false)
  private boolean tmdbMissing;

  @Column(name = "episode_id")
  private Long episodeId;

  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @Column(name = "deleted_at")
  private Instant deletedAt;

  private CowatchEpisode(
      long cowatchTitleId,
      int seasonNumber,
      int episodeNumber,
      int cumulativeNumber,
      NumberSource numberSource,
      Instant now) {
    this.cowatchTitleId = cowatchTitleId;
    this.seasonNumber = seasonNumber;
    this.episodeNumber = episodeNumber;
    this.cumulativeNumber = cumulativeNumber;
    this.numberSource = numberSource;
    this.updatedAt = now;
  }

  /** TMDB 회차 한 행 — 그룹이 없으면 자동 번호 = TMDB 번호다. 통산 번호는 병합이 다시 매긴다. */
  public static CowatchEpisode fromTmdb(
      long cowatchTitleId, int seasonNumber, int episodeNumber, int cumulativeNumber, Instant now) {
    return fromTmdb(
        cowatchTitleId,
        seasonNumber,
        episodeNumber,
        seasonNumber,
        episodeNumber,
        cumulativeNumber,
        now);
  }

  /**
   * TMDB 회차 한 행 — 같이보기 번호는 자동 번호이고 출처는 {@code TMDB}다(§5.2 3항).
   *
   * @param tmdbSeasonNumber TMDB 원래 시즌(대조 키)
   * @param autoSeasonNumber 자동 번호 시즌(그룹이 매긴 번호, 그룹이 없으면 TMDB 번호)
   */
  public static CowatchEpisode fromTmdb(
      long cowatchTitleId,
      int tmdbSeasonNumber,
      int tmdbEpisodeNumber,
      int autoSeasonNumber,
      int autoEpisodeNumber,
      int cumulativeNumber,
      Instant now) {
    CowatchEpisode episode =
        new CowatchEpisode(
            cowatchTitleId,
            autoSeasonNumber,
            autoEpisodeNumber,
            cumulativeNumber,
            NumberSource.TMDB,
            now);
    episode.tmdbSeasonNumber = tmdbSeasonNumber;
    episode.tmdbEpisodeNumber = tmdbEpisodeNumber;
    episode.autoSeasonNumber = autoSeasonNumber;
    episode.autoEpisodeNumber = autoEpisodeNumber;
    return episode;
  }

  /**
   * 어드민이 직접 추가한 회차(SD-37) — TMDB 원래 번호·자동 번호가 없고 번호·러닝타임 출처는 {@code MANUAL}이다. TMDB 다시 받기가 대조하지
   * 않으므로 「TMDB에서 빠짐」이 붙지 않는다.
   *
   * @param runtimeSec 1 이상 — 직접 추가한 회차는 러닝타임이 늘 있다
   */
  public static CowatchEpisode manuallyAdded(
      long cowatchTitleId,
      int seasonNumber,
      int episodeNumber,
      int cumulativeNumber,
      int runtimeSec,
      String titleKo,
      String titleEn,
      LocalDate airDate,
      Instant now) {
    CowatchEpisode episode =
        new CowatchEpisode(
            cowatchTitleId,
            seasonNumber,
            episodeNumber,
            cumulativeNumber,
            NumberSource.MANUAL,
            now);
    episode.runtimeSec = runtimeSec;
    episode.runtimeSource = RuntimeSource.MANUAL;
    episode.titleKo = titleKo;
    episode.titleEn = titleEn;
    episode.airDate = airDate;
    return episode;
  }

  /** 직접 추가한 회차인가 — TMDB 원래 번호가 없다. */
  public boolean isManuallyAdded() {
    return tmdbSeasonNumber == null;
  }

  /**
   * 자동 번호를 바꾼다 — 출처가 {@code TMDB}면 같이보기 번호도 따라간다. {@code MANUAL}이면 같이보기 번호는 그대로다(SD-36).
   *
   * @return 자동 번호나 같이보기 번호가 바뀌었으면 참
   */
  public boolean changeAutoNumber(int seasonNumber, int episodeNumber) {
    boolean changed =
        !Integer.valueOf(seasonNumber).equals(autoSeasonNumber)
            || !Integer.valueOf(episodeNumber).equals(autoEpisodeNumber);
    this.autoSeasonNumber = seasonNumber;
    this.autoEpisodeNumber = episodeNumber;
    if (numberSource == NumberSource.TMDB
        && (this.seasonNumber != seasonNumber || this.episodeNumber != episodeNumber)) {
      this.seasonNumber = seasonNumber;
      this.episodeNumber = episodeNumber;
      changed = true;
    }
    return changed;
  }

  /** 직접 고친 번호 — 출처가 {@code MANUAL}이 되어 그룹 고르기·다시 받기가 덮지 않는다(SD-36). */
  public void changeNumber(int seasonNumber, int episodeNumber) {
    this.seasonNumber = seasonNumber;
    this.episodeNumber = episodeNumber;
    this.numberSource = NumberSource.MANUAL;
  }

  /** 자동 번호로 되돌린다 — TMDB 회차만 된다(직접 추가한 회차는 자동 번호가 없다). */
  public void revertNumber() {
    if (isManuallyAdded()) {
      throw new IllegalStateException("a manually added episode has no automatic number");
    }
    this.seasonNumber = autoSeasonNumber;
    this.episodeNumber = autoEpisodeNumber;
    this.numberSource = NumberSource.TMDB;
  }

  /** TMDB가 주는 칸 넷 — 제목 한·영, 방영일(미뤄지거나 지워져도 그 값, SD-20), 분. */
  public void refreshTmdb(String titleKo, String titleEn, LocalDate airDate, Integer runtimeMin) {
    this.titleKo = titleKo;
    this.titleEn = titleEn;
    this.airDate = airDate;
    this.tmdbRuntimeMin = runtimeMin;
  }

  public void renumber(int cumulativeNumber) {
    this.cumulativeNumber = cumulativeNumber;
  }

  public void markTmdbMissing(boolean tmdbMissing) {
    this.tmdbMissing = tmdbMissing;
  }

  /** 러닝타임 값과 출처를 짝으로 쓴다. 값이 null이면 출처도 null이다. */
  public void changeRuntime(Integer runtimeSec, RuntimeSource runtimeSource) {
    if (runtimeSec == null || runtimeSource == null) {
      this.runtimeSec = null;
      this.runtimeSource = null;
      return;
    }
    this.runtimeSec = runtimeSec;
    this.runtimeSource = runtimeSource;
  }

  /** 링크 — 회차 ID·출처·종류를 쓰고 사라짐 표시를 비운다. */
  public void link(long netflixVideoId, long netflixTitleRef, LinkSource linkSource) {
    this.netflixVideoId = netflixVideoId;
    this.netflixTitleRef = netflixTitleRef;
    this.linkSource = linkSource;
    this.goneVideoId = null;
  }

  /** 사라짐 — 회차 ID를 사라진 ID로 옮긴다. 출처와 종류는 남긴다(돌아오면 제자리·같은 종류로 복구, SD-12). */
  public void markGone() {
    if (netflixVideoId == null) {
      return;
    }
    this.goneVideoId = netflixVideoId;
    this.netflixVideoId = null;
  }

  /** 빈 칸 — 링크 칸 넷을 모두 비운다. */
  public void clearLink() {
    this.netflixVideoId = null;
    this.netflixTitleRef = null;
    this.linkSource = null;
    this.goneVideoId = null;
  }

  public void linkEpisode(Long episodeId) {
    this.episodeId = episodeId;
  }

  /** 작품과 함께 지운다 — 번호는 그대로 둔다(작품이 지워져 같은 번호를 다시 쓸 일이 없다). */
  public void delete(Instant now) {
    this.deletedAt = now;
    this.updatedAt = now;
  }

  /**
   * 직접 추가한 회차 혼자 지우기(LD-17) — 화와 통산 번호를 {@code -id}로 비켜 둔다. 두 유일 제약이 지운 행도 세므로 같은 번호를 다시 쓰게 하려는
   * 것이다. 지우기 전 번호는 이력에만 남는다.
   */
  public void deleteManuallyAdded(Instant now) {
    if (!isManuallyAdded()) {
      throw new IllegalStateException("a TMDB episode is deleted only with its title");
    }
    int parked = Math.toIntExact(-id);
    this.episodeNumber = parked;
    this.cumulativeNumber = parked;
    delete(now);
  }

  public void touch(Instant now) {
    this.updatedAt = now;
  }

  /** 링크가 없고 사라짐 표시도 없는 칸. */
  public boolean isBlank() {
    return netflixVideoId == null && goneVideoId == null;
  }

  public boolean isGone() {
    return netflixVideoId == null && goneVideoId != null;
  }
}
