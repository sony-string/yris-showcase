package com.yris.admin.banner.dto.interdomain.command;

import java.time.Instant;
import java.util.List;

/**
 * 사진 배너 만들기·고치기. 필드는 전부 검증 전 원문이다 — 선검증은 service가 진다.
 *
 * @param bannerId 고칠 배너 — 만들기면 {@code null}
 * @param text 언어별 문구 — 없으면 두 언어 모두 문구 없음
 * @param addToSlots 맨 뒤에 넣을 칸
 * @param actorName 조작한 어드민 — 세션에서 온다
 */
public record SaveMainBannerCommand(
    Long bannerId,
    String pcImageAssetKey,
    String mobileImageAssetKey,
    String linkUrl,
    Text text,
    Instant startsAt,
    Instant endsAt,
    List<SlotInput> addToSlots,
    String actorName) {

  /** 언어별 문구 — 원문 그대로, 한쪽이 {@code null}이면 그 언어 문구 없음. */
  public record Text(Copy ko, Copy en) {}

  /** 한 언어의 문구 — 원문 그대로. */
  public record Copy(String title, String description, String ctaLabel) {}

  /** 칸 하나 — 원문 그대로. */
  public record SlotInput(String lang, String device) {}
}
