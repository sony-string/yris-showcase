package com.yris.core.guide.dto.api.external.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 회차 목록 조회 쿼리 파라미터 (SPEC-FDH-26-episode-dialog ED-d).
 *
 * <p>{@code lang}은 필수·기본값 없음 — 근거는 {@link GuideViewRequest}와 동일(FE 캐시 키가 언어를 담는 전역 규약).
 *
 * @param lang ISO 639-1 2자 · {@code en|ko} 화이트리스트
 */
public record EpisodeListRequest(
    @NotBlank @Pattern(regexp = "en|ko", message = "지원하지 않는 표시 언어다") String lang) {}
