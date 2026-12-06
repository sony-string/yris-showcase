package com.yris.admin.banner.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/** 배너 한 건 — 상태는 조회 시각으로 계산한 값이다. */
public record MainBannerResult(
    long id,
    String kind,
    String status,
    String pcImageAssetKey,
    String pcImageUrl,
    String mobileImageAssetKey,
    String mobileImageUrl,
    String linkUrl,
    Text text,
    Instant startsAt,
    Instant endsAt,
    List<Placement> placements) {

  /** 언어별 문구 — 1위 방도 객체는 있고 세 칸이 모두 {@code null}이다. */
  public record Text(Copy ko, Copy en) {}

  public record Copy(String title, String description, String ctaLabel) {}

  public record Placement(String lang, String device, int position) {}
}
