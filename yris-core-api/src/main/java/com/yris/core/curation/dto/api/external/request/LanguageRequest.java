package com.yris.core.curation.dto.api.external.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 서버가 i18n을 해소해 내리는 조회의 공통 요청 파라미터.
 *
 * <p>검증을 <strong>웹 경계</strong>에 두는 것이 규약이다 — entity에 깔면 검증이 persist 직전으로 밀려 400이 500으로 샌다.
 *
 * <p>{@code @NotBlank}와 {@code @Pattern}을 <strong>함께</strong> 둔다: Bean Validation의
 * {@code @Pattern}은 {@code null}을 통과시키므로, 이것만 두면 {@code lang} 누락이 검증을 그대로 지나 매핑할 컬럼이 없는 상태로 조회까지
 * 내려간다.
 *
 * <p>기본값(예: {@code ko})으로 흡수하지 않는 이유: 영어 사용자가 조용히 한국어를 받는다. 값이 없으면 400으로 끊는다.
 *
 * @param lang ISO 639-1 2자 · {@code en|ko} 화이트리스트
 */
public record LanguageRequest(
    @NotBlank @Pattern(regexp = "en|ko", message = "지원하지 않는 표시 언어다") String lang) {}
