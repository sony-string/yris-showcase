package com.yris.core.banner.dto.api.external.response;

/**
 * 이벤트 목록 카드 한 장. {@code title}·{@code description}·{@code ctaLabel}은 없으면 {@code null}로
 * <strong>실린다</strong>.
 */
public record EventListItemResponse(
    long bannerId,
    String imagePcUrl,
    String imageMobileUrl,
    String linkUrl,
    String title,
    String description,
    String ctaLabel,
    boolean isNew) {}
