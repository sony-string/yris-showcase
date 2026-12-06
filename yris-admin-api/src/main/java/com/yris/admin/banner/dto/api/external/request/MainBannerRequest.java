package com.yris.admin.banner.dto.api.external.request;

import java.time.Instant;
import java.util.List;

/**
 * 배너 만들기·고치기 본문 — {@code POST /v1/main-banners}와 {@code PUT /v1/main-banners/{id}}가 같은 본문을 받는다
 * (SPEC-FDH-391 §4). 검증 애노테이션을 붙이지 않는다 — 선검증은 service가 지고, 슬러그·{@code field}가 응답에 그대로 나가야 한다.
 *
 * @param pcImageAssetKey PC 사진(5:2) 키 — 사진 올리기({@code POST /v1/main-banner-images})가 돌려준 키, {@code
 *     main-banner/}로 시작. 고치기에서 빼면 지금 값 그대로
 * @param mobileImageAssetKey 모바일 사진(4:3) 키 — 규칙은 PC 사진과 같다
 * @param linkUrl 누르면 갈 곳 — {@code https://} 또는 {@code /}로 시작하는 상대 경로. 언어 공통 하나
 * @param text 언어별 문구 — 빼면 두 언어 모두 문구 없음(고치기에서도 보낸 그대로 덮는다)
 * @param startsAt 게시 시작 — 만들기에서 빼면 저장 시각(즉시 시작), 고치기에서 빼면 지금 값 그대로
 * @param endsAt 게시 종료 — 없으면 운영자가 내릴 때까지
 * @param addToSlots 맨 뒤에 넣을 칸 — 이미 든 칸은 건드리지 않는다(빼기는 순서 설정에서)
 */
public record MainBannerRequest(
    String pcImageAssetKey,
    String mobileImageAssetKey,
    String linkUrl,
    Text text,
    Instant startsAt,
    Instant endsAt,
    List<Slot> addToSlots) {

  /** 언어별 문구 — 한쪽을 빼면 그 언어 문구 없음. */
  public record Text(Copy ko, Copy en) {}

  /** 한 언어의 문구 — 제목 40자 · 설명 80자 · 버튼 문구 20자 이하, 모두 선택. */
  public record Copy(String title, String description, String ctaLabel) {}

  /** 칸 하나 — 언어({@code ko|en}) × 기기({@code pc|mobile}). */
  public record Slot(String lang, String device) {}
}
