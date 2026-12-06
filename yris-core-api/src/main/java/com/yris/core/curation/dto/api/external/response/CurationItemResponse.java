package com.yris.core.curation.dto.api.external.response;

/**
 * 큐레이션 카드 한 장의 와이어 형태 — required 4 + nullable 3이 전부다.
 *
 * <p>{@code hasViewableGuide}는 null이 없다. 판정하지 못한 작품은 서버가 {@code true}로 채운다 — 화면은 {@code false}일 때만
 * 카드를 준비 중으로 그린다.
 *
 * <p>정렬 키를 싣지 않는다: 실으면 FE가 그것으로 정렬·분기할 여지가 생겨 "정렬 소유자 = 서버"가 무너진다.
 */
public record CurationItemResponse(
    long animeId,
    String title,
    String coverAssetUrl,
    String genreCode,
    Integer totalEpisodes,
    String recommendationReason,
    boolean hasViewableGuide) {}
