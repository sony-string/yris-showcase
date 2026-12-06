package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_core.main_banner} — 메인 공지 배너 한 행(FDH-391). 표의 소유자는 core-api(V31)이고 어드민이 쓰기 주체다.
 *
 * <p>한 배너가 한국어·영어 문구({@code _ko}·{@code _en} 열)와 PC·모바일 사진 두 장을 함께 갖는다 — 어느 쪽을 보일지는 core-api가 요청의
 * 언어권·기기로 고른다.
 *
 * <p>{@link #KIND_COWATCH_TOP}(같이보기 1위 방)은 마이그레이션이 심은 한 행뿐이고 어드민은 칸에 넣고 빼기만 한다 — 그래서 이 엔티티로 만드는 것은
 * 사진 배너뿐이다. 상태(게시 중·시작 예정·종료됨)는 저장하지 않고 조회 때 기간으로 계산한다.
 */
@Entity
@Table(name = "main_banner")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MainBanner {

  public static final String KIND_COWATCH_TOP = "COWATCH_TOP";
  public static final String KIND_IMAGE = "IMAGE";

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "kind", nullable = false, updatable = false)
  private String kind;

  /** PC 사진(5:2). 1위 방은 {@code null}. */
  @Column(name = "image_pc_asset_key")
  private String pcImageAssetKey;

  /** 모바일 사진(4:3). 1위 방은 {@code null}. */
  @Column(name = "image_mobile_asset_key")
  private String mobileImageAssetKey;

  @Column(name = "link_url")
  private String linkUrl;

  @Column(name = "title_ko")
  private String titleKo;

  @Column(name = "description_ko")
  private String descriptionKo;

  @Column(name = "cta_label_ko")
  private String ctaLabelKo;

  @Column(name = "title_en")
  private String titleEn;

  @Column(name = "description_en")
  private String descriptionEn;

  @Column(name = "cta_label_en")
  private String ctaLabelEn;

  @Column(name = "starts_at", nullable = false)
  private Instant startsAt;

  /** {@code null}이면 운영자가 내릴 때까지 게시된다. */
  @Column(name = "ends_at")
  private Instant endsAt;

  /** 원천이 DB다(DEFAULT now()) — 목록 정렬 축. */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  /** 한 언어의 문구 묶음 — 세 칸 모두 선택이다. */
  public record Copy(String title, String description, String ctaLabel) {}

  public static MainBanner image(
      String pcImageAssetKey,
      String mobileImageAssetKey,
      String linkUrl,
      Copy ko,
      Copy en,
      Instant startsAt,
      Instant endsAt,
      Instant now) {
    MainBanner banner = new MainBanner();
    banner.kind = KIND_IMAGE;
    banner.edit(pcImageAssetKey, mobileImageAssetKey, linkUrl, ko, en, startsAt, endsAt, now);
    return banner;
  }

  /** 사진 배너의 내용 전체를 바꾼다 — 요청이 곧 전체 상태다. 1위 방 배너를 막는 가드는 service가 진다. */
  public void edit(
      String pcImageAssetKey,
      String mobileImageAssetKey,
      String linkUrl,
      Copy ko,
      Copy en,
      Instant startsAt,
      Instant endsAt,
      Instant now) {
    this.pcImageAssetKey = pcImageAssetKey;
    this.mobileImageAssetKey = mobileImageAssetKey;
    this.linkUrl = linkUrl;
    this.titleKo = ko.title();
    this.descriptionKo = ko.description();
    this.ctaLabelKo = ko.ctaLabel();
    this.titleEn = en.title();
    this.descriptionEn = en.description();
    this.ctaLabelEn = en.ctaLabel();
    this.startsAt = startsAt;
    this.endsAt = endsAt;
    this.updatedAt = now;
  }

  /** 한국어권 문구 — 1위 방은 세 칸 모두 {@code null}이다. */
  public Copy koCopy() {
    return new Copy(titleKo, descriptionKo, ctaLabelKo);
  }

  /** 영어권 문구 — 1위 방은 세 칸 모두 {@code null}이다. */
  public Copy enCopy() {
    return new Copy(titleEn, descriptionEn, ctaLabelEn);
  }

  public boolean isCowatchTop() {
    return KIND_COWATCH_TOP.equals(kind);
  }
}
