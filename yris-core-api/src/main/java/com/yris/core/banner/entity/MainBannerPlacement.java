package com.yris.core.banner.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 칸(언어 × 기기)마다 배너 순서. 같은 배너가 여러 칸에 들 수 있다. */
@Entity
@Getter
@Table(name = "main_banner_placement")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MainBannerPlacement {

  @EmbeddedId private Key key;

  /** 칸 안 순서 — 1부터. 번호에 구멍이 있을 수 있어 정렬에만 쓴다. */
  private int position;

  /**
   * 기본 키 — 칸 + 배너.
   *
   * @param lang {@code ko|en}
   * @param device {@code pc|mobile}
   * @param bannerId {@link MainBanner#getId()}
   */
  @Embeddable
  public record Key(String lang, String device, @Column(name = "banner_id") Long bannerId) {}
}
