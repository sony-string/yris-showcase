package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_core.main_banner_config} — 같이보기 섹션 스위치. 서비스 전체 한 행이다(FDH-391 SD-5).
 *
 * <p>켜져 있으면 메인 맨 위가 배너 대신 기존 「지금 가장 많이 보는 방」 섹션이다. 행은 core-api 마이그레이션이 켠 채로 심고, 어드민은 값만 바꾼다.
 */
@Entity
@Table(name = "main_banner_config")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MainBannerConfig {

  /** 유일한 행 — 표가 {@code CHECK (id = 1)}로 이 하나만 허용한다. */
  public static final short ROW_ID = 1;

  @Id private short id;

  @Column(name = "spotlight_on", nullable = false)
  private boolean spotlightOn;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  public void changeSpotlightOn(boolean spotlightOn, Instant now) {
    this.spotlightOn = spotlightOn;
    this.updatedAt = now;
  }
}
