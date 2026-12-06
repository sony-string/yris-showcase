package com.yris.core.anime.dto.api.external.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 목록·검색 공용 요청 파라미터. 검증은 웹 경계 몫이다(backend/conventions.md).
 *
 * <p>{@code lang}의 {@code @NotBlank}+{@code @Pattern} 병기 이유는 curation {@code LanguageRequest}와 같다 —
 * {@code @Pattern}만 두면 {@code null}이 통과한다(도메인 크로스 참조 제한으로 그 타입을 재사용하지 못해 규약을 복제한다).
 *
 * <p>{@code q}는 <strong>상한(100자)만</strong> 검증한다 — 하한·내용 검증이 없는 것은 규약이다: 정규화 후 빈 문자열(공백·구두점만)은 400이
 * 아니라 전량 반환 경로다(SPEC-FDH-27-list §2 · 판정은 SQL 안에서).
 *
 * @param lang ISO 639-1 2자 · {@code en|ko} 화이트리스트
 * @param q 검색어 · 선택적
 */
public record AnimeListRequest(
    @NotBlank @Pattern(regexp = "en|ko", message = "지원하지 않는 표시 언어다") String lang,
    @Size(max = 100) String q) {}
