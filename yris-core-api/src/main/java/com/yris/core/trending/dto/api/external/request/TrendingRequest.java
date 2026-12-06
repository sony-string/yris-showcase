package com.yris.core.trending.dto.api.external.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 순위 조회 파라미터 — 작품 목록({@code AnimeListRequest})과 같은 검증이다. 도메인 크로스 참조 제한으로 그 타입을 재사용하지 못해 규약을 복제한다.
 *
 * @param lang ISO 639-1 2자 · {@code en|ko} 화이트리스트
 */
public record TrendingRequest(
    @NotBlank @Pattern(regexp = "en|ko", message = "지원하지 않는 표시 언어다") String lang) {}
