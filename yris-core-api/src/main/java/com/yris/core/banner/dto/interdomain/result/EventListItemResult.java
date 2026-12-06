package com.yris.core.banner.dto.interdomain.result;

/**
 * 이벤트 목록 카드 한 장. 문구는 언어권 열에서 고른 값이고, 비었으면 {@code null}이다.
 *
 * @param imagePcUrl PC 사진(5:2) — 서버가 조립한 절대 URL
 * @param imageMobileUrl 모바일 사진(4:3) — 서버가 조립한 절대 URL
 * @param isNew 카드 NEW 배지
 */
public record EventListItemResult(
    long bannerId,
    String imagePcUrl,
    String imageMobileUrl,
    String linkUrl,
    String title,
    String description,
    String ctaLabel,
    boolean isNew) {}
