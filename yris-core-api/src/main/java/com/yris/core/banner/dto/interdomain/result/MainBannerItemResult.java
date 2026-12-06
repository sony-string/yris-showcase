package com.yris.core.banner.dto.interdomain.result;

/**
 * 배너 한 장. {@code COWATCH_TOP}이면 {@code id}·{@code kind} 말고는 전부 {@code null}이다.
 *
 * @param kind {@code COWATCH_TOP|IMAGE}
 * @param imageUrl 서버가 조립한 절대 URL
 */
public record MainBannerItemResult(
    long id,
    String kind,
    String imageUrl,
    String linkUrl,
    String title,
    String description,
    String ctaLabel) {}
