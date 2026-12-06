package com.yris.admin.banner.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 배너 한 건(SPEC-FDH-391 §4). 목록·한 건·만들기·고치기·칸 조회가 같은 모양을 쓴다.
 *
 * @param kind {@code COWATCH_TOP}·{@code IMAGE}
 * @param status {@code LIVE}(게시 중)·{@code SCHEDULED}(시작 예정)·{@code ENDED}(종료됨) — 1위 방은 늘 {@code
 *     ALWAYS}
 * @param pcImageAssetKey 고치기 본문에 그대로 다시 보낼 PC 사진 키. 1위 방은 {@code null}
 * @param pcImageUrl PC 사진 완성 URL. 1위 방은 {@code null}
 * @param mobileImageAssetKey 모바일 사진 키. 1위 방은 {@code null}
 * @param mobileImageUrl 모바일 사진 완성 URL. 1위 방은 {@code null}
 * @param text 언어별 문구 — 1위 방도 객체는 있고 세 칸이 모두 {@code null}이다
 * @param placements 이 배너가 든 칸 전부 — 한국어 PC · 한국어 모바일 · 영어 PC · 영어 모바일 순
 */
public record MainBannerResponse(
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

  public record Text(Copy ko, Copy en) {}

  public record Copy(String title, String description, String ctaLabel) {}

  public record Placement(String lang, String device, int position) {}
}
