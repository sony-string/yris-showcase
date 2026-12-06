package com.yris.core.banner.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 메인 공지 배너 한 행(SPEC-FDH-391 §2). 쓰기는 어드민이 하고 이 앱은 읽기만 한다.
 *
 * <p>게시 상태는 저장하지 않는다 — {@link #startsAt}·{@link #endsAt}로 조회 때 계산한다.
 *
 * <p>한 배너가 PC·모바일 사진과 한국어·영어 문구를 함께 갖는다 — 어느 쪽을 내릴지는 조회 칸(언어권 × 기기)이 정한다.
 */
@Entity
@Getter
@Table(name = "main_banner")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MainBanner {

  @Id private Long id;

  @Enumerated(EnumType.STRING)
  private MainBannerKind kind;

  /** PC 사진(5:2). */
  @Column(name = "image_pc_asset_key")
  private String imagePcAssetKey;

  /** 모바일 사진(4:3). */
  @Column(name = "image_mobile_asset_key")
  private String imageMobileAssetKey;

  /** 언어 공통 링크. */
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

  @Column(name = "starts_at")
  private Instant startsAt;

  /** {@code null}이면 종료 없음. */
  @Column(name = "ends_at")
  private Instant endsAt;
}
