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
 * {@code yris_cowatch.tier_item} — 온라인 애니 티어표의 작품 풀 항목 하나. 모든 티어표가 같은 풀을 쓴다.
 *
 * <p>표의 소유자는 cowatch-api다. 어드민은 넣고 고치기만 하고 행을 지우지 않는다 — 티어표 배치가 이 행을 외래키로 가리키므로 삭제는 {@link
 * Status#DELETED} 표시이고 되돌리지 않는다.
 *
 * <p>{@code anime_id}는 가이드 작품의 논리 참조다(외래키·전파 없음). 포스터 키는 그 작품 커버 키를 그대로 가리킬 수 있다 — 키가 내용 해시라 커버를
 * 바꿔도 옛 객체가 남는다.
 */
@Entity
@Table(name = "tier_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TierItem {

  /** 보관은 새 티어표와 미선정 칸에서만 빠지고, 삭제는 모든 티어표에서 빠진다(티어표를 다시 열 때 반영). */
  public enum Status {
    ACTIVE,
    ARCHIVED,
    DELETED
  }

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "title", nullable = false)
  private String title;

  @Column(name = "poster_asset_key")
  private String posterAssetKey;

  @Column(name = "anime_id", updatable = false)
  private Long animeId;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false)
  private Status status;

  /** 작품 풀 순서 — 미선정 칸이 이 순서로 그려진다. 같은 값이면 {@code id}가 가른다. */
  @Column(name = "sort_order", nullable = false)
  private int sortOrder;

  /** 첫 방영 연도 — 채우기 전이면 null. */
  @Column(name = "first_aired_year")
  private Integer firstAiredYear;

  /** 첫 방영 분기(1~4) — 채우기 전이면 null. */
  @Column(name = "first_aired_quarter")
  private Integer firstAiredQuarter;

  /** 인기도(0 이상) — 채우기 전이면 null. */
  @Column(name = "popularity")
  private Integer popularity;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  /** 작품 추가 — 언제나 ACTIVE로 들어간다. 시각은 응답에 바로 싣도록 DB 기본값 대신 서버 시계로 적는다. */
  public static TierItem active(
      String title,
      Long animeId,
      String posterAssetKey,
      int sortOrder,
      Integer firstAiredYear,
      Integer firstAiredQuarter,
      Integer popularity,
      Instant now) {
    TierItem item = new TierItem();
    item.title = title;
    item.animeId = animeId;
    item.posterAssetKey = posterAssetKey;
    item.status = Status.ACTIVE;
    item.sortOrder = sortOrder;
    item.firstAiredYear = firstAiredYear;
    item.firstAiredQuarter = firstAiredQuarter;
    item.popularity = popularity;
    item.createdAt = now;
    item.updatedAt = now;
    return item;
  }

  public void rename(String title, Instant now) {
    this.title = title;
    this.updatedAt = now;
  }

  public void changeStatus(Status status, Instant now) {
    this.status = status;
    this.updatedAt = now;
  }

  public void changePoster(String posterAssetKey, Instant now) {
    this.posterAssetKey = posterAssetKey;
    this.updatedAt = now;
  }

  public void changeFirstAiredYear(Integer firstAiredYear, Instant now) {
    this.firstAiredYear = firstAiredYear;
    this.updatedAt = now;
  }

  public void changeFirstAiredQuarter(Integer firstAiredQuarter, Instant now) {
    this.firstAiredQuarter = firstAiredQuarter;
    this.updatedAt = now;
  }

  public void changePopularity(Integer popularity, Instant now) {
    this.popularity = popularity;
    this.updatedAt = now;
  }

  /**
   * @return 자리가 실제로 바뀌었는가 — 그대로면 쓰지 않는다
   */
  public boolean moveTo(int sortOrder, Instant now) {
    if (this.sortOrder == sortOrder) {
      return false;
    }
    this.sortOrder = sortOrder;
    this.updatedAt = now;
    return true;
  }
}
