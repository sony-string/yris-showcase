package com.yris.admin.crossdb.core.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** {@link MainBannerPlacement}의 복합 키 — (언어, 기기, 배너). */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class MainBannerPlacementId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private String lang;

  private String device;

  private Long bannerId;
}
