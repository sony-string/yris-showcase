package com.yris.core.banner.dto.api.external.response;

/**
 * 배너 한 장 — 종류마다 실리는 필드가 다르다. 웹 zod가 {@code kind}로 가르고 모르는 {@code kind}는 버린다.
 *
 * <p>사진 장의 {@code title}·{@code description}·{@code ctaLabel}은 없으면 {@code null}로
 * <strong>실린다</strong> — 그래서 {@code NON_NULL} 대신 모양을 둘로 나눴다.
 */
public sealed interface MainBannerItemResponse
    permits MainBannerItemResponse.CowatchTop, MainBannerItemResponse.Image {

  long id();

  String kind();

  /** 같이보기 1위 방 자리. 내용은 웹이 같이보기 로비에서 채운다. */
  record CowatchTop(long id, String kind) implements MainBannerItemResponse {}

  /** 사진 배너. */
  record Image(
      long id,
      String kind,
      String imageUrl,
      String linkUrl,
      String title,
      String description,
      String ctaLabel)
      implements MainBannerItemResponse {}
}
