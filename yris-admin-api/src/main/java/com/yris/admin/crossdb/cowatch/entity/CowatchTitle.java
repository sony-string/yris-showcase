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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_cowatch.cowatch_title} — 같이보기 작품 하나 = TMDB 작품 하나(SD-19).
 *
 * <p>표의 소유자는 cowatch-api다(D-37 5항). 어드민은 쓰기만 하고 스키마를 관리하지 않는다 — 제약·타입의 정본은 형제 마이그레이션
 * (SPEC-FDH-230-catalog §3.1)이다.
 *
 * <p>상태·개수는 저장하지 않는다(LD-6). 실패 표시({@code last_error_*})는 다시 받기·다시 수집만 남긴다(SD-8).
 */
@Entity
@Table(name = "cowatch_title")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CowatchTitle {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tmdb_id", nullable = false, updatable = false)
  private long tmdbId;

  /** TV·영화 — 작품 추가 때만 정하고 바꾸지 않는다. {@code tmdb_id}와 함께 작품을 구분한다(SD-32). */
  @Enumerated(EnumType.STRING)
  @Column(name = "kind", nullable = false, updatable = false)
  private TitleKind kind;

  @Column(name = "title_ko")
  private String titleKo;

  @Column(name = "title_en")
  private String titleEn;

  @Column(name = "anime_id")
  private Long animeId;

  /** 목록용 포스터(16:9) — 로비 카드·순위 썸네일. */
  @Column(name = "cover_asset_key")
  private String coverAssetKey;

  /** 메인 배너용 포스터(5:2) — 메인 큰 카드·캐러셀. 비어 있어도 목록용으로 채우지 않는다(대신 쓰는 것은 같이보기 서버가 응답 때). */
  @Column(name = "banner_asset_key")
  private String bannerAssetKey;

  /** 고른 TMDB 에피소드 그룹 ID(24자) — 없으면 null이고 번호는 TMDB 그대로다(SD-35). 이름과 함께 채우고 비운다. */
  @Column(name = "tmdb_episode_group_id")
  private String tmdbEpisodeGroupId;

  /** 고른 그룹의 TMDB 이름 — 다시 받기가 갱신한다. */
  @Column(name = "tmdb_episode_group_name")
  private String tmdbEpisodeGroupName;

  @Column(name = "published", nullable = false)
  private boolean published;

  /** 정기 갱신 켜짐 — 정기 갱신 화면의 대상(SD-40). 작품 추가 때 거짓이고 켜고 끄기만 바꾼다. */
  @Column(name = "auto_refresh", nullable = false)
  private boolean autoRefresh;

  @Column(name = "upcoming_skipped", nullable = false)
  private int upcomingSkipped;

  @Column(name = "last_collected_at")
  private Instant lastCollectedAt;

  @Column(name = "last_collected_by")
  private String lastCollectedBy;

  @Enumerated(EnumType.STRING)
  @Column(name = "last_error_stage")
  private CollectStage lastErrorStage;

  @Column(name = "last_error_code")
  private String lastErrorCode;

  @Column(name = "last_error_message")
  private String lastErrorMessage;

  /** 원천이 DB다(DEFAULT now()) — 목록의 최근 추가 순 축이다. */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @Column(name = "deleted_at")
  private Instant deletedAt;

  private CowatchTitle(TitleKind kind, long tmdbId, Instant now) {
    this.kind = kind;
    this.tmdbId = tmdbId;
    this.updatedAt = now;
  }

  /** 작품 추가 — 첫 수집 시각·수행자가 함께 찍힌다(§3.3 {@code lastCollectedAt}은 null이 없다). */
  public static CowatchTitle collected(
      TitleKind kind,
      long tmdbId,
      String titleKo,
      String titleEn,
      int upcomingSkipped,
      Instant collectedAt,
      String collectedBy) {
    CowatchTitle title = new CowatchTitle(kind, tmdbId, collectedAt);
    title.titleKo = titleKo;
    title.titleEn = titleEn;
    title.upcomingSkipped = upcomingSkipped;
    title.lastCollectedAt = collectedAt;
    title.lastCollectedBy = collectedBy;
    return title;
  }

  public void rename(String titleKo, String titleEn) {
    this.titleKo = titleKo;
    this.titleEn = titleEn;
  }

  public void countUpcoming(int upcomingSkipped) {
    this.upcomingSkipped = upcomingSkipped;
  }

  /** 다시 받기·다시 수집 성공 — 실패 표시를 지우고 수집 시각을 갱신한다(SD-8). */
  public void collectSucceeded(Instant at, String by) {
    this.lastErrorStage = null;
    this.lastErrorCode = null;
    this.lastErrorMessage = null;
    this.lastCollectedAt = at;
    this.lastCollectedBy = by;
    this.updatedAt = at;
  }

  /** 다시 받기·다시 수집 실패 — {@code last_*}만 바꾼다. 회차·링크·연결·공개는 그대로다(SD-8). */
  public void collectFailed(
      CollectStage stage, String code, String message, Instant at, String by) {
    this.lastErrorStage = stage;
    this.lastErrorCode = code;
    this.lastErrorMessage = message;
    this.lastCollectedAt = at;
    this.lastCollectedBy = by;
    this.updatedAt = at;
  }

  /**
   * OTT 다시 수집 성공·실패 보고 — 작품 칸은 수집 시각·수집자만 바꾼다(SPEC-FDH-409-admin §5.4). 실패·성공 표시는 작품×OTT 상태 행에 남고,
   * 작품 칸 실패 표시({@code TMDB})는 그대로다.
   */
  public void ottCollected(Instant at, String by) {
    this.lastCollectedAt = at;
    this.lastCollectedBy = by;
    this.updatedAt = at;
  }

  /** TMDB 다시 받기 실패 표시가 있나 — 작품 칸 실패는 {@code TMDB} 단계만 읽는다(옛 {@code NETFLIX} 값은 상태 행으로 옮겨졌다). */
  public boolean hasTmdbError() {
    return lastErrorCode != null && lastErrorStage == CollectStage.TMDB;
  }

  /**
   * 그룹 칸 둘을 함께 쓴다({@code cowatch_title_episode_group_pair_check}). ID가 null이면 둘 다 비운다.
   *
   * @param groupName ID가 있으면 null이 아니다 — TMDB 이름이 비면 호출부가 ID로 채운다
   */
  public void changeEpisodeGroup(String groupId, String groupName) {
    if (groupId == null) {
      this.tmdbEpisodeGroupId = null;
      this.tmdbEpisodeGroupName = null;
      return;
    }
    this.tmdbEpisodeGroupId = groupId;
    this.tmdbEpisodeGroupName = groupName == null ? groupId : groupName;
  }

  public void linkAnime(Long animeId) {
    this.animeId = animeId;
  }

  public void changeCover(String coverAssetKey) {
    this.coverAssetKey = coverAssetKey;
  }

  public void changeBanner(String bannerAssetKey) {
    this.bannerAssetKey = bannerAssetKey;
  }

  public void publish(boolean published) {
    this.published = published;
  }

  public void changeAutoRefresh(boolean autoRefresh) {
    this.autoRefresh = autoRefresh;
  }

  /** soft delete — 공개 중이면 DB CHECK가 막는다(호출부가 먼저 409로 거른다). */
  public void delete(Instant now) {
    this.deletedAt = now;
    this.updatedAt = now;
  }

  public void touch(Instant now) {
    this.updatedAt = now;
  }
}
