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
 * {@code yris_cowatch.cowatch_episode_link} — 회차 하나 × OTT 하나의 링크(SPEC-FDH-409-admin §5.1,
 * ARCH-FDH-409 §4).
 *
 * <p><strong>행은 링크·사라짐 두 모양만 만든다.</strong> 빈 칸은 행이 없는 것이다 — 링크를 떼면 행을 지운다. DB의 {@code
 * cowatch_episode_link_state_check}가 허락하는 모양을 코드가 지키게 링크 칸은 {@link #link}·{@link #markGone}으로만 바꾼다.
 *
 * <p>길이·구간 초는 TVING만 채운다(LD-1). 쿠팡플레이는 길이만 채우고 구간은 늘 null이다(쿠팡 목록에 구간이 없다). 넷플릭스 행은 늘 null이다 — 사용자
 * 쪽은 회차 러닝타임을 쓴다. 구간은 둘 다 비거나 끝 > 시작이다(0~0은 저장 전에 비운다).
 */
@Entity
@Table(name = "cowatch_episode_link")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CowatchEpisodeLink {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "cowatch_episode_id", nullable = false, updatable = false)
  private long cowatchEpisodeId;

  @Enumerated(EnumType.STRING)
  @Column(name = "provider", nullable = false, updatable = false)
  private Provider provider;

  @Column(name = "video_id")
  private String videoId;

  /** 링크(사라진 링크 포함)를 준 OTT 작품 행. */
  @Column(name = "ott_title_ref")
  private Long ottTitleRef;

  @Enumerated(EnumType.STRING)
  @Column(name = "link_source")
  private LinkSource linkSource;

  @Column(name = "gone_video_id")
  private String goneVideoId;

  @Column(name = "runtime_sec")
  private Integer runtimeSec;

  @Column(name = "opening_start_sec")
  private Integer openingStartSec;

  @Column(name = "opening_end_sec")
  private Integer openingEndSec;

  @Column(name = "recap_start_sec")
  private Integer recapStartSec;

  @Column(name = "recap_end_sec")
  private Integer recapEndSec;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  /**
   * 링크 행의 길이·구간 — TVING·쿠팡플레이 목록이 준 값(쿠팡플레이는 길이만). 넷플릭스는 {@link #NONE}.
   *
   * @param runtimeSec 1 이상 또는 null
   * @param opening {@code [시작, 끝]}, 끝 > 시작 — 빈 구간은 null
   */
  public record Media(Integer runtimeSec, Span opening, Span recap) {

    public static final Media NONE = new Media(null, null, null);
  }

  /** 구간 하나 — 끝 > 시작 ≥ 0. */
  public record Span(int startSec, int endSec) {}

  private CowatchEpisodeLink(
      long cowatchEpisodeId,
      Provider provider,
      String videoId,
      long ottTitleRef,
      LinkSource linkSource,
      Instant now) {
    this.cowatchEpisodeId = cowatchEpisodeId;
    this.provider = provider;
    this.videoId = videoId;
    this.ottTitleRef = ottTitleRef;
    this.linkSource = linkSource;
    this.updatedAt = now;
  }

  /** 새 링크 행. */
  public static CowatchEpisodeLink linked(
      long cowatchEpisodeId,
      Provider provider,
      String videoId,
      long ottTitleRef,
      LinkSource linkSource,
      Media media,
      Instant now) {
    CowatchEpisodeLink link =
        new CowatchEpisodeLink(cowatchEpisodeId, provider, videoId, ottTitleRef, linkSource, now);
    link.changeMedia(media);
    return link;
  }

  /** 링크 — 코드·출처·종류를 쓰고 사라짐 표시를 비운다. */
  public void link(String videoId, long ottTitleRef, LinkSource linkSource) {
    this.videoId = videoId;
    this.ottTitleRef = ottTitleRef;
    this.linkSource = linkSource;
    this.goneVideoId = null;
  }

  /** 사라짐 — 코드를 사라진 코드로 옮긴다. 출처와 종류는 남긴다(돌아오면 제자리·같은 종류로 복구). */
  public void markGone() {
    if (videoId == null) {
      return;
    }
    this.goneVideoId = videoId;
    this.videoId = null;
  }

  /**
   * 길이·구간을 덮는다.
   *
   * @return 값이 바뀌었으면 참
   */
  public boolean changeMedia(Media media) {
    Media to = media == null ? Media.NONE : media;
    if (to.equals(media())) {
      return false;
    }
    this.runtimeSec = to.runtimeSec();
    this.openingStartSec = to.opening() == null ? null : to.opening().startSec();
    this.openingEndSec = to.opening() == null ? null : to.opening().endSec();
    this.recapStartSec = to.recap() == null ? null : to.recap().startSec();
    this.recapEndSec = to.recap() == null ? null : to.recap().endSec();
    return true;
  }

  public Media media() {
    return new Media(
        runtimeSec,
        openingStartSec == null ? null : new Span(openingStartSec, openingEndSec),
        recapStartSec == null ? null : new Span(recapStartSec, recapEndSec));
  }

  public void touch(Instant now) {
    this.updatedAt = now;
  }

  public boolean isLinked() {
    return videoId != null;
  }

  public boolean isGone() {
    return videoId == null && goneVideoId != null;
  }
}
