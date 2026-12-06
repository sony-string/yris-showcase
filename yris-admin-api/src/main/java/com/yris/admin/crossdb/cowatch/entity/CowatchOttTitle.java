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
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code yris_cowatch.cowatch_ott_title} — 같이보기 작품에 붙은 OTT 작품 하나(SPEC-FDH-409-admin §5.1,
 * ARCH-FDH-409 §4).
 *
 * <p>OTT 제목은 저장하지 않는다(NFR-3). 외부 ID는 문자열이다 — 넷플릭스는 10진 숫자, TVING은 {@code P\d{9}}(영화는 {@code
 * M\d{1,9}}, FDH-409 SD-40), 쿠팡플레이는 소문자 UUID.
 *
 * <p>판({@code version})은 TVING만 있고 넷플릭스·쿠팡플레이는 null이다({@code cowatch_ott_title_version_check}). 시작
 * 회차는 어드민이 고른 값 그대로 저장한다 — 비었으면 다시 수집마다 앞 작품 다음으로 계산한다(LD-13).
 */
@Entity
@Table(name = "cowatch_ott_title")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CowatchOttTitle {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "cowatch_title_id", nullable = false, updatable = false)
  private long cowatchTitleId;

  @Enumerated(EnumType.STRING)
  @Column(name = "provider", nullable = false, updatable = false)
  private Provider provider;

  @Column(name = "external_id", nullable = false, updatable = false)
  private String externalId;

  @Enumerated(EnumType.STRING)
  @Column(name = "found_by", nullable = false, updatable = false)
  private FoundBy foundBy;

  /** 그 OTT 안 붙인 순서 — 뗀 행까지 세어 늘 커진다. */
  @Column(name = "attach_order", nullable = false, updatable = false)
  private int attachOrder;

  @Column(name = "title_mismatch", nullable = false, updatable = false)
  private boolean titleMismatch;

  /** 빈 회차가 없어 끼우지 못한 영상 코드. 끼우기·다시 수집마다 이번 값으로 바뀐다. */
  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "leftover_video_ids", nullable = false)
  private List<String> leftoverVideoIds = new ArrayList<>();

  /** 어드민이 고른 시작 회차 — 비었으면 null(앞 작품 다음). 넷플릭스는 늘 null이다. */
  @Column(name = "start_cowatch_episode_id", updatable = false)
  private Long startCowatchEpisodeId;

  @Enumerated(EnumType.STRING)
  @Column(name = "version", updatable = false)
  private TvingVersion version;

  @Column(name = "bundle_code", updatable = false)
  private String bundleCode;

  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "deleted_at")
  private Instant deletedAt;

  private CowatchOttTitle(
      long cowatchTitleId,
      Provider provider,
      String externalId,
      FoundBy foundBy,
      int attachOrder,
      boolean titleMismatch) {
    this.cowatchTitleId = cowatchTitleId;
    this.provider = provider;
    this.externalId = externalId;
    this.foundBy = foundBy;
    this.attachOrder = attachOrder;
    this.titleMismatch = titleMismatch;
  }

  /** 넷플릭스 작품 — 판·묶음·시작 회차가 없다. */
  public static CowatchOttTitle netflix(
      long cowatchTitleId,
      long netflixTitleId,
      FoundBy foundBy,
      int attachOrder,
      boolean titleMismatch) {
    return new CowatchOttTitle(
        cowatchTitleId,
        Provider.NETFLIX,
        Long.toString(netflixTitleId),
        foundBy,
        attachOrder,
        titleMismatch);
  }

  /**
   * TVING 작품 — 늘 검색으로 찾는다({@code SEARCH}).
   *
   * @param startCowatchEpisodeId 어드민이 고른 시작 회차, 비었으면 null
   * @param bundleCode 묶음 코드 {@code T\d{9}}, 없으면 null
   */
  public static CowatchOttTitle tving(
      long cowatchTitleId,
      String tvingTitleId,
      TvingVersion version,
      String bundleCode,
      Long startCowatchEpisodeId,
      int attachOrder,
      boolean titleMismatch) {
    CowatchOttTitle title =
        new CowatchOttTitle(
            cowatchTitleId,
            Provider.TVING,
            tvingTitleId,
            FoundBy.SEARCH,
            attachOrder,
            titleMismatch);
    title.version = version;
    title.bundleCode = bundleCode;
    title.startCowatchEpisodeId = startCowatchEpisodeId;
    return title;
  }

  /**
   * TVING 영화 — 어드민이 링크를 직접 넣을 때 서버가 만든다({@code MANUAL}, FDH-409 SD-40). 외부 ID는 영화 코드({@code
   * M\d{1,9}}, 재생 코드와 같다)이고 묶음·시작 회차가 없다.
   *
   * @param version 어드민 확장이 TVING 응답으로 정한 판(SD-41)
   */
  public static CowatchOttTitle tvingMovie(
      long cowatchTitleId, String movieCode, TvingVersion version, int attachOrder) {
    CowatchOttTitle title =
        new CowatchOttTitle(
            cowatchTitleId, Provider.TVING, movieCode, FoundBy.MANUAL, attachOrder, false);
    title.version = version;
    return title;
  }

  /**
   * 쿠팡플레이 작품 — 어드민이 작품 주소·UUID를 직접 넣는다({@code MANUAL}). 판·묶음이 없다(더빙판은 따로인 작품이다).
   *
   * @param coupangPlayTitleId 작품 UUID(소문자)
   * @param startCowatchEpisodeId 어드민이 고른 시작 회차, 비었으면 null
   */
  public static CowatchOttTitle coupangPlay(
      long cowatchTitleId,
      String coupangPlayTitleId,
      Long startCowatchEpisodeId,
      int attachOrder,
      boolean titleMismatch) {
    CowatchOttTitle title =
        new CowatchOttTitle(
            cowatchTitleId,
            Provider.COUPANG_PLAY,
            coupangPlayTitleId,
            FoundBy.MANUAL,
            attachOrder,
            titleMismatch);
    title.startCowatchEpisodeId = startCowatchEpisodeId;
    return title;
  }

  /**
   * 쿠팡플레이 영화 — 어드민이 링크를 직접 넣을 때 서버가 만든다({@code MANUAL}, cowatch-extension#66 계약서 §14). 외부 ID는 영화
   * UUID(재생 UUID와 같다)이고 판·묶음·시작 회차가 없다.
   */
  public static CowatchOttTitle coupangPlayMovie(
      long cowatchTitleId, String movieId, int attachOrder) {
    return coupangPlay(cowatchTitleId, movieId, null, attachOrder, false);
  }

  public void replaceLeftovers(List<String> leftoverVideoIds) {
    this.leftoverVideoIds = new ArrayList<>(leftoverVideoIds);
  }

  /** 직접 넣은 회차는 남는 회차에서 뺀다. 없으면 그대로다. */
  public boolean removeLeftover(String videoId) {
    if (!leftoverVideoIds.contains(videoId)) {
      return false;
    }
    List<String> remaining = new ArrayList<>(leftoverVideoIds);
    remaining.remove(videoId);
    this.leftoverVideoIds = remaining;
    return true;
  }

  /** 떼기 또는 작품 삭제 — soft delete. */
  public void delete(Instant now) {
    this.deletedAt = now;
  }

  /** 넷플릭스 작품 ID — 넷플릭스 행만 부른다. */
  public long netflixTitleId() {
    return Long.parseLong(externalId);
  }
}
