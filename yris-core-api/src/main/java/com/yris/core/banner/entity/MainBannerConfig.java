package com.yris.core.banner.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 메인 배너 설정 — 서비스 전체에 한 행이다. 어드민이 바꾸고 이 앱은 읽기만 한다. */
@Entity
@Getter
@Table(name = "main_banner_config")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MainBannerConfig {

  /** 설정 행의 id — 테이블이 {@code id = 1}만 허용한다. */
  public static final short ID = 1;

  @Id private Short id;

  /** 켜져 있으면 메인 맨 위가 배너 대신 「지금 가장 많이 보는 방」 섹션이다. */
  @Column(name = "spotlight_on")
  private boolean spotlightOn;
}
